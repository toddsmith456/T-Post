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
 *  - [BridgePlatform.MASTODON]: public Mastodon API (`/api/v1/accounts/lookup` + `/statuses`)
 *    with automatic `.rss` XML fallback for non-Mastodon Fediverse servers
 *  - [BridgePlatform.TELEGRAM]: static HTML preview (`https://t.me/s/<channel>`)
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
        BridgePlatform.MASTODON -> fetchMastodon(canonicalUrl)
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
        // Bluesky and Mastodon self-replies are already fetched inline with the timeline feed.
        BridgePlatform.BLUESKY, BridgePlatform.MASTODON, BridgePlatform.TELEGRAM -> null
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

    // ── Mastodon / Fediverse ─────────────────────────────────────────────────

    private suspend fun fetchMastodon(canonicalUrl: String): FacebookProfileData = withContext(Dispatchers.IO) {
        val handle = SocialBridgeUrlNormalizer.parseMastodonHandle(canonicalUrl)
            ?: throw IOException("Invalid Mastodon / Fediverse handle or URL.")
        val encodedAcct = URLEncoder.encode(handle.username, "UTF-8")
        val base = "https://${handle.instanceHost}"

        val apiResult = runCatching {
            val accountJson = getString(
                url = "$base/api/v1/accounts/lookup?acct=$encodedAcct",
                accept = "application/json",
                errorLabel = "Mastodon account lookup",
            )
            val accountId = (lenientJson.parseToJsonElement(accountJson).jsonObject["id"] as? JsonPrimitive)
                ?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw IOException("Mastodon account lookup returned no ID")
            val statusesJson = getString(
                url = "$base/api/v1/accounts/$accountId/statuses?exclude_reblogs=true&limit=25",
                accept = "application/json",
                errorLabel = "Mastodon statuses",
            )
            MastodonBridgeParser.parseApiResponses(accountJson, statusesJson, handle)
        }.onFailure {
            TLog.w(it, "social-bridge: Mastodon API failed for %s, trying RSS fallback", canonicalUrl)
        }.getOrNull()

        if (apiResult != null) return@withContext apiResult

        val rssXml = getString(
            url = "${handle.canonicalUrl}.rss",
            accept = "application/rss+xml, application/xml, text/xml, */*",
            errorLabel = "Fediverse RSS feed",
        )
        MastodonBridgeParser.parseRssFallback(rssXml, handle)
            ?: throw IOException("Could not read public posts from ${handle.displayHandle}.")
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
