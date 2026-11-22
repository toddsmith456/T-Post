package social.tbone.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import social.tbone.di.ImageClientProvider
import social.tbone.logging.TLog
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches public Facebook profile metadata, timeline posts, and post images
 * over plain OkHttp — no Meta SDK, no login required, and routed through
 * T-Post's Tor/Orbot-aware [ImageClientProvider] client.
 *
 * Strategy:
 *  1. Primary: `https://www.facebook.com/plugins/page.php?href=<url>&tabs=timeline`
 *     (~85 KB, structured `PagePluginV2.react` JSON with name, bio, avatar,
 *     banner, and the 5 most recent posts including multi-photo albums and
 *     shared stories).
 *  2. Secondary / Enrichment: `https://www.facebook.com/<profile>` desktop SSR
 *     HTML — used when the plugin doesn't cover the profile (e.g. a personal
 *     profile) or during setup (`enrichProfile = true`) to pick up a higher-res
 *     `og:image` avatar or missing bio/banner.
 */
@Singleton
class FacebookProfileFetcher @Inject constructor() {

    @Volatile private var derivedFrom: OkHttpClient? = null
    @Volatile private var derived: OkHttpClient? = null

    /**
     * Fetches the profile and latest public posts for [canonicalUrl].
     *
     * @param enrichProfile when true (used on bridge creation / profile refresh),
     *   also fetches the desktop SSR page when bio or high-res avatar can be improved.
     */
    suspend fun fetch(
        canonicalUrl: String,
        enrichProfile: Boolean = false,
        includeDesktopForComments: Boolean = false,
    ): FacebookProfileData = withContext(Dispatchers.IO) {
        val pluginData = runCatching { fetchPagePlugin(canonicalUrl) }
            .onFailure { TLog.w(it, "fb-bridge: plugin fetch failed for %s", canonicalUrl) }
            .getOrNull()

        val needsDesktop = pluginData == null ||
            includeDesktopForComments ||
            (enrichProfile && (pluginData.bio.isBlank() || pluginData.avatarUrl.isNullOrBlank() || isLowResAvatar(pluginData.avatarUrl)))

        val desktopData = if (needsDesktop) {
            runCatching { fetchDesktopPage(canonicalUrl) }
                .onFailure { TLog.w(it, "fb-bridge: desktop fetch failed for %s", canonicalUrl) }
                .getOrNull()
        } else {
            null
        }

        when {
            pluginData != null -> FacebookHtmlParser.merge(pluginData, desktopData)
            desktopData != null -> desktopData
            else -> throw IOException(
                "Could not read public posts from this Facebook profile. Make sure the profile or page is public and the URL is right.",
            )
        }
    }

    /**
     * Fetches a specific public Facebook post permalink to inspect its top-level
     * comments for a pinned (or top) comment authored by the same Facebook account.
     */
    suspend fun fetchPinnedCommentForPost(
        permalinkUrl: String,
        pageId: String?,
        pageName: String,
        canonicalUrl: String,
    ): FacebookPinnedCommentData? = withContext(Dispatchers.IO) {
        if (!FacebookHtmlParser.isPostPermalink(permalinkUrl, canonicalUrl)) {
            return@withContext null
        }
        val request = Request.Builder()
            .url(permalinkUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Sec-Fetch-User", "?1")
            .header("Sec-Fetch-Dest", "document")
            .get()
            .build()

        httpClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                TLog.w("fb-bridge: post permalink HTTP %d for %s", response.code, permalinkUrl)
                return@withContext null
            }
            val html = response.body?.string().orEmpty()
            FacebookHtmlParser.parsePostPermalinkForPinnedComment(
                html = html,
                pageId = pageId,
                pageName = pageName,
                canonicalUrl = canonicalUrl,
            )
        }
    }

    /**
     * Downloads an image URL to a temporary file inside [stagingDir].
     * Caller owns deleting the returned file after uploading to Blossom.
     */
    suspend fun downloadImageToFile(
        imageUrl: String,
        stagingDir: File,
        prefix: String = "fb-img",
    ): File = withContext(Dispatchers.IO) {
        stagingDir.mkdirs()
        val request = Request.Builder()
            .url(imageUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .get()
            .build()

        httpClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Image download failed (HTTP ${response.code})")
            }
            val body = response.body ?: throw IOException("Empty image response")
            val contentType = response.header("Content-Type")?.lowercase().orEmpty()
            val ext = when {
                contentType.contains("png") -> "png"
                contentType.contains("webp") -> "webp"
                contentType.contains("gif") -> "gif"
                else -> "jpg"
            }
            val outFile = File.createTempFile("${prefix}_", ".$ext", stagingDir)
            try {
                body.byteStream().use { input ->
                    outFile.outputStream().use { output ->
                        val copied = input.copyTo(output, DEFAULT_BUFFER_SIZE)
                        if (copied <= 0L) throw IOException("Downloaded image was empty")
                    }
                }
                outFile
            } catch (e: Exception) {
                runCatching { outFile.delete() }
                throw e
            }
        }
    }

    // ── Internals ────────────────────────────────────────────────────────────

    private fun fetchPagePlugin(canonicalUrl: String): FacebookProfileData? {
        val encoded = URLEncoder.encode(canonicalUrl, "UTF-8")
        val pluginUrl = "https://www.facebook.com/plugins/page.php" +
            "?href=$encoded&tabs=timeline&width=500&height=700" +
            "&small_header=false&adapt_container_width=true&hide_cover=false&show_facepile=false"

        val request = Request.Builder()
            .url(pluginUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()

        httpClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Facebook plugin HTTP ${response.code}")
            }
            val html = response.body?.string().orEmpty()
            return FacebookHtmlParser.parsePagePluginHtml(html, canonicalUrl)
        }
    }

    private fun fetchDesktopPage(canonicalUrl: String): FacebookProfileData? {
        val request = Request.Builder()
            .url(canonicalUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Sec-Fetch-User", "?1")
            .header("Sec-Fetch-Dest", "document")
            .get()
            .build()

        httpClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Facebook page HTTP ${response.code}")
            }
            val html = response.body?.string().orEmpty()
            return FacebookHtmlParser.parseDesktopProfileHtml(html, canonicalUrl)
        }
    }

    private fun isLowResAvatar(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val m = Regex("""[sp](\d{2,4})x(\d{2,4})""").find(url)
        val size = m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return false
        return size < 320
    }

    private fun httpClient(): OkHttpClient {
        val base = ImageClientProvider.client
        derived?.let { if (derivedFrom === base) return it }
        val built = base.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        derived = built
        derivedFrom = base
        return built
    }

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    }
}
