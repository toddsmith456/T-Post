package social.tbone.media

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import social.tbone.settings.AppSettings
import social.tbone.settings.OrbotHelper
import social.tbone.settings.OrbotStatus
import timber.log.Timber
import java.io.File
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

data class AndroidDownloadedMedia(
    val file: File,
    val displayName: String,
    val mime: String,
    val extension: String,
    val workDir: File,
)

/**
 * Bundled yt-dlp + FFmpeg downloader on Android (via `youtubedl-android`),
 * supporting the same 1,750+ websites, Video/Audio format conversions, and
 * quality options as DBase Downloader — with zero third-party proxy servers
 * and full Tor/Orbot proxy support when T-Post's Tor mode is enabled.
 */
@Singleton
class LinkedMediaDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appSettings: AppSettings,
) {
    private val initMutex = Mutex()
    @Volatile private var initialized = false
    private val activeProcessId = AtomicReference<String?>(null)

    suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(context)
                runCatching { FFmpeg.getInstance().init(context) }
                    .onFailure { Timber.w(it, "linked downloader: FFmpeg init warning") }
                initialized = true
                Timber.i("linked downloader: yt-dlp + FFmpeg initialized")
            }
        }
    }

    /** Resolves active Tor/Orbot proxy URL for yt-dlp when Tor mode is enabled. */
    private suspend fun activeProxyUrl(): String? {
        if (!appSettings.torEnabled.value) return null
        val status = OrbotHelper.getStatus(context)
        val connected = status as? OrbotStatus.InstalledAndConnected
            ?: throw IllegalStateException("Tor is enabled in T-Post, but Orbot is not connected")
        val scheme = if (connected.proxyType == Proxy.Type.HTTP) "http" else "socks5h"
        return "$scheme://127.0.0.1:${connected.port}"
    }

    /** Probes metadata (title, uploader, duration, thumbnail, available streams) via yt-dlp. */
    suspend fun probe(rawUrl: String): LinkedMediaInfo = withContext(Dispatchers.IO) {
        val url = LinkedMediaCommandBuilder.extractFirstUrl(rawUrl)
            ?: throw IllegalArgumentException("Enter a valid http(s) media link")
        ensureInitialized()

        val ytReq = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-warnings")
            activeProxyUrl()?.let { addOption("--proxy", it) }
        }
        val info = YoutubeDL.getInstance().getInfo(ytReq)
        val extractor = info.extractor.orEmpty()
        val webpage = info.webpageUrl?.takeIf { it.isNotBlank() } ?: url

        val formats = info.formats.orEmpty().mapNotNull { f ->
            val id = f.formatId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val ext = f.ext.orEmpty()
            if (ext.equals("mhtml", ignoreCase = true) || ext.equals("none", ignoreCase = true)) {
                return@mapNotNull null
            }
            val vcodec = f.vcodec.orEmpty()
            val acodec = f.acodec.orEmpty()
            if (vcodec.equals("none", ignoreCase = true) && acodec.equals("none", ignoreCase = true)) {
                return@mapNotNull null
            }
            val size = when {
                f.fileSize > 0L -> f.fileSize
                f.fileSizeApproximate > 0L -> f.fileSizeApproximate
                else -> null
            }
            LinkedMediaFormatOption(
                formatId = id,
                ext = ext,
                resolution = if (f.width > 0 && f.height > 0) "${f.width}x${f.height}" else "",
                height = f.height.takeIf { it > 0 },
                width = f.width.takeIf { it > 0 },
                fps = f.fps.takeIf { it > 0 },
                vcodec = vcodec,
                acodec = acodec,
                abrKbps = f.abr.takeIf { it > 0 } ?: f.tbr.takeIf { it > 0 },
                filesizeBytes = size,
                formatNote = f.formatNote.orEmpty(),
            )
        }.sortedWith(
            compareByDescending<LinkedMediaFormatOption> { it.hasVideo }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.abrKbps ?: 0 }
        )

        LinkedMediaInfo(
            url = url,
            title = info.title?.takeIf { it.isNotBlank() } ?: "media",
            uploader = info.uploader.orEmpty(),
            durationSeconds = info.duration.takeIf { it > 0 }?.toLong(),
            thumbnailUrl = info.thumbnail?.takeIf { it.isNotBlank() },
            extractor = extractor,
            providerName = LinkedMediaCommandBuilder.friendlyProviderName(extractor, webpage),
            webpageUrl = webpage,
            formats = formats,
        )
    }

    /** Downloads & optionally converts/merges [request] into an isolated cache directory. */
    suspend fun download(
        request: LinkedMediaDownloadRequest,
        knownTitle: String? = null,
        onProgress: (Float, Long, String) -> Unit,
    ): AndroidDownloadedMedia = withContext(Dispatchers.IO) {
        val cleanUrl = LinkedMediaCommandBuilder.extractFirstUrl(request.url)
            ?: throw IllegalArgumentException("Enter a valid http(s) media link")
        ensureInitialized()

        val normalizedReq = request.copy(url = cleanUrl)
        val jobId = "tpost-dl-${UUID.randomUUID()}"
        val workDir = File(File(context.cacheDir, "linked-downloads"), jobId).apply { mkdirs() }
        val template = File(workDir, "%(title).100B.%(ext)s").absolutePath
        val proxyUrl = activeProxyUrl()

        val ytReq = YoutubeDLRequest(cleanUrl)
        for ((flag, value) in LinkedMediaCommandBuilder.buildOptionPairs(normalizedReq, template, proxyUrl)) {
            if (value == null) ytReq.addOption(flag) else ytReq.addOption(flag, value)
        }

        activeProcessId.set(jobId)
        try {
            YoutubeDL.getInstance().execute(ytReq, jobId) { progress, etaInSeconds, line ->
                val detail = when {
                    line.contains("[ExtractAudio]") || line.contains("[Merger]") || line.contains("[VideoRemuxer]") ->
                        "Converting / merging with FFmpeg…"
                    progress >= 0f -> buildString {
                        append("Downloading ${progress.toInt()}%")
                        if (etaInSeconds > 0L) append(" · ETA ${etaInSeconds}s")
                    }
                    line.isNotBlank() -> line.trim().take(90)
                    else -> "Downloading media…"
                }
                onProgress(progress, etaInSeconds, detail)
            }

            val outputFile = workDir.listFiles()
                ?.filter {
                    it.isFile &&
                        !it.name.endsWith(".part") &&
                        !it.name.endsWith(".ytdl") &&
                        !it.name.endsWith(".temp")
                }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException("Download completed but produced no media file")

            val ext = outputFile.extension.lowercase()
            val mime = LinkedMediaCommandBuilder.mimeForDownloadedFile(outputFile.name, normalizedReq)
            val displayName = LinkedMediaCommandBuilder.sanitizeDisplayFilename(
                title = knownTitle?.takeIf { it.isNotBlank() } ?: outputFile.nameWithoutExtension,
                extension = ext,
            )

            AndroidDownloadedMedia(
                file = outputFile,
                displayName = displayName,
                mime = mime,
                extension = ext,
                workDir = workDir,
            )
        } catch (t: Throwable) {
            runCatching { workDir.deleteRecursively() }
            throw t
        } finally {
            activeProcessId.compareAndSet(jobId, null)
        }
    }

    /** Stops the currently running yt-dlp/FFmpeg process if any. */
    fun cancelActiveDownload(): Boolean {
        val pid = activeProcessId.getAndSet(null) ?: return false
        return runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }.getOrDefault(false)
    }

    /** Updates the bundled yt-dlp Python extractor zip in place (no app reinstall required). */
    suspend fun updateEngine(): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE)
        when (status) {
            YoutubeDL.UpdateStatus.DONE -> "yt-dlp engine updated to latest release"
            YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp engine is already up to date"
            else -> "yt-dlp update check complete"
        }
    }
}
