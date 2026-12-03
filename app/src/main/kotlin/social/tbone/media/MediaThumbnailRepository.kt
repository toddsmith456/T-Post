package social.tbone.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import social.tbone.db.BlossomBlobEntity
import social.tbone.di.ImageClientProvider
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gallery thumbnails for the MEDIA tab, generated locally from the remote
 * Blossom bytes:
 *
 *  - **images** — decoded with heavy subsampling and re-encoded as a tiny
 *    JPEG (≤ [IMAGE_THUMB_DIM] px, quality [IMAGE_THUMB_QUALITY]) so a grid
 *    cell costs a few KB of memory and no repeated full-image downloads;
 *  - **videos** — the **first frame**, pulled with [MediaMetadataRetriever]
 *    from a bounded temporary download, re-encoded to the same tiny size.
 *
 * Everything is keyed by the blob's SHA-256 (content-addressed, so a copy in
 * another folder reuses the same thumbnail) and cached on disk under
 * `cacheDir/media-thumbs` — which the duress wipe already clears — plus a
 * small in-memory LRU.
 *
 * Data-use guardrails: downloads are capped ([MAX_IMAGE_BYTES],
 * [MAX_VIDEO_BYTES]); anything larger simply keeps the file glyph instead of
 * burning mobile data for a 160 px picture. Generation is single-flight per
 * blob, so scrolling a grid never stacks duplicate downloads.
 */
@Singleton
class MediaThumbnailRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val thumbsDir: File = File(context.cacheDir, "media-thumbs").apply { mkdirs() }
    private val tmpDir: File = File(context.cacheDir, "media-thumb-tmp").apply { mkdirs() }

    private val memCache = object : LruCache<String, File>(96) {
        override fun sizeOf(key: String, value: File): Int = 1
    }

    private val mutexes = ConcurrentHashMap<String, Mutex>()

    /** True for the categories this repository can thumbnail (image + video). */
    fun isThumbSource(mime: String?, name: String?): Boolean =
        when (FileKinds.categoryOf(mime, name)) {
            FileCategory.IMAGE -> FileKinds.isThumbnailable(mime, name)
            FileCategory.VIDEO -> true
            else -> false
        }

    /** The cached thumbnail file, or null when not generated (yet). */
    fun cachedThumbnail(blob: BlossomBlobEntity): File? {
        val key = cacheKey(blob)
        memCache.get(key)?.takeIf { it.exists() && it.length() > 0 }?.let { return it }
        val onDisk = thumbFile(key)
        return if (onDisk.exists() && onDisk.length() > 0) {
            memCache.put(key, onDisk)
            onDisk
        } else {
            null
        }
    }

    /**
     * Returns the thumbnail for [blob], generating (and disk-caching) it on
     * first use. Null when the category cannot be thumbnailed, the download is
     * too large/offline, or the bytes cannot be decoded — callers fall back to
     * the file glyph.
     */
    suspend fun getOrGenerate(blob: BlossomBlobEntity): File? {
        if (!isThumbSource(blob.mime, blob.name)) return null
        val key = cacheKey(blob)
        cachedThumbnail(blob)?.let { return it }
        val mutex = mutexes.getOrPut(key) { Mutex() }
        return mutex.withLock {
            cachedThumbnail(blob)?.let { return@withLock it }
            val generated = runCatching {
                when (FileKinds.categoryOf(blob.mime, blob.name)) {
                    FileCategory.IMAGE -> generateImageThumbnail(blob, key)
                    FileCategory.VIDEO -> generateVideoThumbnail(blob, key)
                    else -> null
                }
            }.onFailure {
                Timber.w(it, "media-thumbs: thumbnail generation failed for %s", blob.name)
            }.getOrNull()
            if (generated != null) memCache.put(key, generated)
            generated
        }
    }

    // ── Generation ───────────────────────────────────────────────────────────

    private fun generateImageThumbnail(blob: BlossomBlobEntity, key: String): File? {
        val stage = File(tmpDir, "$key.img")
        if (!downloadToFile(blob.url, stage, MAX_IMAGE_BYTES)) {
            stage.delete()
            return null
        }
        try {
            // Bounds first, then subsample so even a 50 MP photo decodes to
            // roughly thumbnail size in one pass.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(stage.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth / (sample * 2), bounds.outHeight / (sample * 2)) >= IMAGE_THUMB_DIM) {
                sample *= 2
            }
            val decoded = BitmapFactory.decodeFile(
                stage.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            ) ?: return null
            val thumb = scaleToFit(decoded, IMAGE_THUMB_DIM)
            decoded.recycle()
            return writeJpegAtomic(thumb, thumbFile(key), IMAGE_THUMB_QUALITY).also { thumb.recycle() }
        } finally {
            stage.delete()
        }
    }

    private fun generateVideoThumbnail(blob: BlossomBlobEntity, key: String): File? {
        val stage = File(tmpDir, "$key.vid")
        if (!downloadToFile(blob.url, stage, MAX_VIDEO_BYTES)) {
            stage.delete()
            return null
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(stage.absolutePath)
            // The first frame — exactly what the user asked for.
            val frame = retriever.getFrameAtTime(0) ?: return null
            val thumb = scaleToFit(frame, VIDEO_THUMB_DIM)
            frame.recycle()
            return writeJpegAtomic(thumb, thumbFile(key), VIDEO_THUMB_QUALITY).also { thumb.recycle() }
        } finally {
            runCatching { retriever.release() }
            stage.delete()
        }
    }

    private fun scaleToFit(source: Bitmap, maxDim: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxDim) return source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        val ratio = maxDim.toFloat() / longest
        val w = (source.width * ratio).toInt().coerceAtLeast(1)
        val h = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    /** Writes to `<target>.tmp` then renames, so readers never see partial files. */
    private fun writeJpegAtomic(bitmap: Bitmap, target: File, quality: Int): File? {
        val tmp = File(thumbsDir, "${target.name}.tmp")
        return runCatching {
            tmp.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                out.flush()
            }
            if (tmp.exists() && tmp.length() > 0) {
                if (target.exists()) target.delete()
                if (tmp.renameTo(target)) target else null
            } else {
                tmp.delete()
                null
            }
        }.getOrNull()
    }

    /**
     * Streams [url] to [dest] via the app's shared (Tor-aware) client, refusing
     * to store more than [maxBytes]. False when unreachable, too large or empty.
     */
    private fun downloadToFile(url: String, dest: File, maxBytes: Long): Boolean {
        if (url.isBlank()) return false
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "T-Post (media thumbnails)")
                .get()
                .build()
            ImageClientProvider.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching false
                val body = response.body ?: return@runCatching false
                val known = body.contentLength()
                if (known > maxBytes) return@runCatching false
                var total = 0L
                dest.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            total += n
                            if (total > maxBytes) {
                                out.flush()
                                return@runCatching false
                            }
                            out.write(buf, 0, n)
                        }
                    }
                }
                total > 0L
            }
        }.getOrElse {
            Timber.w(it, "media-thumbs: download failed for %s", url.take(80))
            dest.delete()
            false
        }
    }

    // ── Cache plumbing ───────────────────────────────────────────────────────

    private fun cacheKey(blob: BlossomBlobEntity): String =
        blob.sha256.takeIf { it.isNotBlank() } ?: "url-${blob.url.hashCode()}"

    private fun thumbFile(key: String): File = File(thumbsDir, "$key.jpg")

    private companion object {
        /** Longest edge of a generated thumbnail, in pixels. */
        const val IMAGE_THUMB_DIM = 160
        const val VIDEO_THUMB_DIM = 192

        /** Ultra-compressed on purpose: "tiny, see what it is". */
        const val IMAGE_THUMB_QUALITY = 30
        const val VIDEO_THUMB_QUALITY = 38

        /** Data-use caps — above these the glyph fallback wins. */
        const val MAX_IMAGE_BYTES = 30L * 1024L * 1024L
        const val MAX_VIDEO_BYTES = 25L * 1024L * 1024L
    }
}