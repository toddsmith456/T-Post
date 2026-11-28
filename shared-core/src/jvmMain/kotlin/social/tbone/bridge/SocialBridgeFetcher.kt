package social.tbone.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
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
 * Unified Tor/Orbot-aware fetcher for all supported [BridgePlatform]s:
 *  - [BridgePlatform.FACEBOOK]: delegates to [FacebookProfileFetcher]
 *  - [BridgePlatform.BLUESKY]: official unauthenticated ATProto AppView (`public.api.bsky.app`)
 *  - [BridgePlatform.SUBSTACK]: publication RSS (`/feed`) with the archive JSON API
 *    (`/api/v1/archive`) as fallback; posts are parsed as NIP-23 long-form articles
 *  - [BridgePlatform.MYSPACE]: public profile HTML + hydration payload
 *  - [BridgePlatform.TELEGRAM]: static HTML preview (`https://t.me/s/<channel>`)
 *
 * Mastodon / Fediverse was removed in 0.8.4; see [BridgePlatform.RETIRED_IDS].
 */
@Singleton
class SocialBridgeFetcher @Inject constructor(
    private val facebookFetcher: FacebookProfileFetcher,
) {

    @Volatile private var derivedFrom: OkHttpClient? = null
    @Volatile private var derived: OkHttpClient? = null

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fetch(
        platform: BridgePlatform,
        canonicalUrl: String,
        enrichProfile: Boolean = false,
        includeDesktopForComments: Boolean = false,
    ): FacebookProfileData = when (platform) {
        BridgePlatform.FACEBOOK -> facebookFetcher.fetch(
            canonicalUrl = canonicalUrl,
            enrichProfile = enrichProfile,
            includeDesktopForComments = includeDesktopForComments,
        )
        BridgePlatform.BLUESKY -> fetchBluesky(canonicalUrl)
        BridgePlatform.SUBSTACK -> fetchSubstack(canonicalUrl)
        BridgePlatform.MYSPACE -> fetchMySpace(canonicalUrl)
        BridgePlatform.TELEGRAM -> fetchTelegram(canonicalUrl)
    }

    suspend fun fetchPinnedCommentForPost(
        platform: BridgePlatform,
        permalinkUrl: String,
        pageId: String?,
        pageName: String,
        canonicalUrl: String,
    ): FacebookPinnedCommentData? = when (platform) {
        BridgePlatform.FACEBOOK -> facebookFetcher.fetchPinnedCommentForPost(
            permalinkUrl = permalinkUrl,
            pageId = pageId,
            pageName = pageName,
            canonicalUrl = canonicalUrl,
        )
        // No other platform exposes an author-pinned comment we can resolve separately.
        BridgePlatform.BLUESKY,
        BridgePlatform.SUBSTACK,
        BridgePlatform.MYSPACE,
        BridgePlatform.TELEGRAM,
        -> null
    }

    suspend fun downloadImageToFile(
        imageUrl: String,
        stagingDir: File,
        prefix: String = "bridge-img",
    ): File = facebookFetcher.downloadImageToFile(imageUrl, stagingDir, prefix)

    // ── Bluesky ──────────────────────────────────────────────────────────────

    private suspend fun fetchBluesky(canonicalUrl: String): FacebookProfileData = withContext(Dispatchers.IO) {
        val actor = SocialBridgeUrlNormalizer.extractBlueskyActor(canonicalUrl)
            ?: throw IOException("Invalid Bluesky handle or URL.")
        val encoded = URLEncoder.encode(actor, "UTF-8")

        val profileJson = getString(
            url = "https://public.api.bsky.app/xrpc/app.bsky.actor.getProfile?actor=$encoded",
            accept = "application/json",
            errorLabel = "Bluesky profile",
        )
        val feedJson = getString(
            url = "https://public.api.bsky.app/xrpc/app.bsky.feed.getAuthorFeed?actor=$encoded&limit=25&filter=posts_with_replies",
            accept = "application/json",
            errorLabel = "Bluesky feed",
        )
        BlueskyBridgeParser.parse(profileJson, feedJson, canonicalUrl)
    }

    // ── Substack ─────────────────────────────────────────────────────────────

    /**
     * Fetches a Substack publication.
     *
     * RSS first because it carries the complete `content:encoded` body; the archive
     * JSON API only as a fallback, since some publications disable the feed and a
     * few serve it behind a paywall gate. When both are unreachable the error says
     * which two things were tried, because the fix differs (wrong subdomain vs.
     * custom domain vs. feed disabled).
     */
    private suspend fun fetchSubstack(canonicalUrl: String): FacebookProfileData = withContext(Dispatchers.IO) {
        val base = canonicalUrl.trimEnd('/')
        val feedFailure: Throwable?
        val feedResult = runCatching {
            val xml = getString(
                url = "$base/feed",
                accept = "application/rss+xml, application/xml, text/xml, */*",
                errorLabel = "Substack feed",
            )
            SubstackBridgeParser.parseFeed(xml, base)
                ?: throw IOException("Substack feed contained no readable posts")
        }
        feedFailure = feedResult.exceptionOrNull()
        feedResult.getOrNull()?.let { return@withContext it }

        TLog.w(feedFailure, "social-bridge: Substack feed failed for %s, trying archive API", base)

        runCatching {
            val archiveJson = getString(
                url = "$base/api/v1/archive?sort=new&limit=20",
                accept = "application/json",
                errorLabel = "Substack archive",
            )
            SubstackBridgeParser.parseArchive(archiveJson, base)
                ?: throw IOException("Substack archive returned no readable posts")
        }.getOrElse { archiveFailure ->
            throw IOException(
                "Could not read $base as a Substack publication (feed: " +
                    "${feedFailure?.message ?: "unavailable"}; archive: ${archiveFailure.message}). " +
                    "Check the subdomain, or paste the publication's own domain if it is custom.",
                archiveFailure,
            )
        }
    }

    // ── MySpace ──────────────────────────────────────────────────────────────

    /**
     * Fetches a public MySpace profile.
     *
     * MySpace serves most timelines only to signed-in sessions, so a profile page
     * that parses to an identity but no posts is reported as such — creating a
     * bridge that would mirror nothing forever is the failure mode worth avoiding.
     */
    private suspend fun fetchMySpace(canonicalUrl: String): FacebookProfileData = withContext(Dispatchers.IO) {
        val base = canonicalUrl.trimEnd('/')
        val html = runCatching {
            getString(
                url = base,
                accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                errorLabel = "MySpace profile",
            )
        }.recoverCatching { primary ->
            TLog.w(primary, "social-bridge: MySpace profile page failed for %s, trying /stream", base)
            getString(
                url = "$base/stream",
                accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                errorLabel = "MySpace stream",
            )
        }.getOrElse { failure ->
            throw IOException(
                "Could not reach ${base.substringAfter("://")} on MySpace (${failure.message}).",
                failure,
            )
        }

        val profile = MySpaceBridgeParser.parseProfile(html, base)
            ?: throw IOException("MySpace returned an unreadable page for $base.")
        if (!MySpaceBridgeParser.hasReadableTimeline(profile)) {
            throw IOException(
                "MySpace exposed no public posts for @${profile.pageId ?: base}. " +
                    "Most profiles are visible to signed-in users only, so there is nothing to mirror.",
            )
        }
        profile
    }

    // ── Telegram Public Channels ─────────────────────────────────────────────

    private suspend fun fetchTelegram(canonicalUrl: String): FacebookProfileData = withContext(Dispatchers.IO) {
        val channel = SocialBridgeUrlNormalizer.normalizeTelegramChannel(canonicalUrl)
            ?: throw IOException("Invalid Telegram channel username or t.me link.")
        val html = getString(
            url = "https://t.me/s/$channel",
            accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            errorLabel = "Telegram channel",
        )
        TelegramBridgeParser.parseChannelHtml(html, channel)
            ?: throw IOException("Could not read public Telegram channel @$channel. Make sure it is a public channel (not a private group).")
    }

    // ── Shared HTTP helper ───────────────────────────────────────────────────

    private fun getString(url: String, accept: String, errorLabel: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", accept)
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()

        httpClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("$errorLabel request failed (HTTP ${response.code})")
            }
            return response.body?.string().orEmpty().ifBlank {
                throw IOException("$errorLabel returned an empty response")
            }
        }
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
