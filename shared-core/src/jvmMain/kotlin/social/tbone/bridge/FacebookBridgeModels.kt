package social.tbone.bridge

import social.tbone.nostr.EventKind

/**
 * Supported source platforms for T-Post's unified Social Bridges engine.
 *
 * [postKind] is the Nostr kind used for mirrored posts. Everything bridged is a
 * `kind 1` note except Substack, whose essays are published as **NIP-23 long-form
 * articles** (`kind 30023`) so titles, headings and multi-thousand-word bodies
 * survive the trip. See [FacebookBridgeNoteBuilder.buildLongFormNote].
 *
 * Mastodon / Fediverse (`MASTODON`) was removed as an option in 0.8.4 — see
 * [RETIRED_IDS], which exists so that bridges created by older versions keep
 * parsing instead of silently being re-interpreted as Facebook.
 */
enum class BridgePlatform(
    val id: String,
    val displayName: String,
    val shortTag: String,
    val handlePrefix: String,
    val inputLabel: String,
    val inputPlaceholder: String,
    val pinnedCommentLabel: String,
    val sourceLinkLabel: String,
    val postKind: Int = EventKind.TEXT_NOTE,
) {
    FACEBOOK(
        id = "FACEBOOK",
        displayName = "Facebook",
        shortTag = "FB",
        handlePrefix = "fb/",
        inputLabel = "Facebook profile URL or username",
        inputPlaceholder = "e.g. NASA or facebook.com/NASA",
        pinnedCommentLabel = "Bridge pinned comments by same account (e.g. links)",
        sourceLinkLabel = "Append Facebook link to bridged notes",
    ),
    BLUESKY(
        id = "BLUESKY",
        displayName = "Bluesky",
        shortTag = "BSKY",
        handlePrefix = "bsky/",
        inputLabel = "Bluesky handle or profile URL",
        inputPlaceholder = "e.g. bsky.app or alice.bsky.social",
        pinnedCommentLabel = "Bridge author self-replies (e.g. follow-up links)",
        sourceLinkLabel = "Append Bluesky post link to bridged notes",
    ),
    SUBSTACK(
        id = "SUBSTACK",
        displayName = "Substack",
        shortTag = "SUBSTACK",
        handlePrefix = "substack/",
        inputLabel = "Substack publication URL or subdomain",
        inputPlaceholder = "e.g. newsletter.substack.com",
        pinnedCommentLabel = "Not used — Substack posts carry no pinned comments",
        sourceLinkLabel = "Append Substack article link to bridged articles",
        // Long-form essays become NIP-23 articles, never kind-1 notes.
        postKind = EventKind.LONG_FORM_ARTICLE,
    ),
    MYSPACE(
        id = "MYSPACE",
        displayName = "MySpace",
        shortTag = "MYSPACE",
        handlePrefix = "myspace/",
        inputLabel = "MySpace profile URL or username",
        inputPlaceholder = "e.g. myspace.com/tom or tom",
        pinnedCommentLabel = "Not used — MySpace exposes no pinned comments publicly",
        sourceLinkLabel = "Append MySpace post link to bridged notes",
    ),
    TELEGRAM(
        id = "TELEGRAM",
        displayName = "Telegram",
        shortTag = "TG",
        handlePrefix = "tg/",
        inputLabel = "Public Telegram channel username or t.me URL",
        inputPlaceholder = "e.g. durov or t.me/durov",
        pinnedCommentLabel = "Bridge pinned channel follow-ups when available",
        sourceLinkLabel = "Append Telegram post link to bridged notes",
    ),

    /**
     * FUTO Harbor — the distributed social network built on the Polycentric
     * Protocol. A Harbor identity lives on one or more user-chosen servers;
     * posts are signed protobuf events in append-only collections. The bridge
     * reads the identity's feed over gRPC (`FeedsService.GetIdentityFeed`) and
     * its profile over `ProfileService.GetProfile`.
     *
     * Canonical URL form is `"<server-url>|<64-hex identity key>"` — the pipe
     * keeps one identity per server unique in the bridges table while the
     * server part stays a plain https URL for the gRPC calls.
     */
    HARBOR(
        id = "HARBOR",
        displayName = "Harbor",
        shortTag = "HRBR",
        handlePrefix = "harbor/",
        inputLabel = "Harbor server URL",
        inputPlaceholder = "e.g. https://harbor.example.com — plus your 64-hex identity key",
        pinnedCommentLabel = "Not used — Harbor exposes no pinned comments",
        sourceLinkLabel = "Append Harbor post link to bridged notes (when the server exposes one)",
    );

    /** True for platforms that still mirror as long-form NIP-23 articles. */
    val isLongForm: Boolean get() = postKind == EventKind.LONG_FORM_ARTICLE

    companion object {
        /**
         * Platforms that were once offered and no longer are. Rows persisted by
         * older versions still carry these ids, so they must keep resolving to a
         * *recognisable* value — silently falling back to [FACEBOOK] would make
         * the sync try to scrape a Fediverse URL through the Facebook fetcher.
         */
        val RETIRED_IDS: Set<String> = setOf("MASTODON")

        /** Exact lookup; `null` for retired or unknown ids. */
        fun fromIdOrNull(raw: String?): BridgePlatform? =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }

        fun fromId(raw: String?): BridgePlatform = fromIdOrNull(raw) ?: FACEBOOK

        /** True when [raw] names a platform this build no longer supports. */
        fun isRetired(raw: String?): Boolean =
            RETIRED_IDS.any { it.equals(raw?.trim(), ignoreCase = true) }

        /**
         * Label for a stored platform id, including retired ones, so the bridges
         * list never mislabels an old Mastodon bridge as "Facebook".
         */
        fun displayNameForId(raw: String?): String = when {
            isRetired(raw) -> "Mastodon (retired)"
            else -> fromIdOrNull(raw)?.displayName ?: raw?.takeIf { it.isNotBlank() } ?: "Unknown"
        }
    }
}

/**
 * How a bridged post is timestamped on Nostr.
 *
 * - [BRIDGED_TIME] (the default): the event carries the time T-Post bridged it
 *   — when the note was actually created and signed. Relays always accept it,
 *   and the chronological order on Nostr reflects the bridge, not the source.
 * - [MATCHED_TIME]: the event carries the *original* publication time reported
 *   by the source platform, so the note lines up with the post's real place in
 *   time. Posts whose timestamp is missing, zero, or impossibly far in the
 *   future (beyond [FUTURE_SKEW_GRACE_SEC], to absorb device clock skew) fall
 *   back to bridge time.
 */
enum class BridgeTimestampMode(val id: String, val label: String, val shortLabel: String) {
    BRIDGED_TIME("bridged", "time bridged (when T-Post posted it)", "BRIDGED"),
    MATCHED_TIME("matched", "matched original post time", "MATCHED"),
    ;

    /** The event timestamp this mode produces for a post created at [sourceCreatedAtSec]. */
    fun resolveCreatedAt(sourceCreatedAtSec: Long, nowSec: Long): Long = when (this) {
        BRIDGED_TIME -> nowSec
        MATCHED_TIME -> sourceCreatedAtSec.takeIf {
            it > 0L && it <= nowSec + FUTURE_SKEW_GRACE_SEC
        } ?: nowSec
    }

    companion object {
        /** Tolerated future clock skew between source platform and device. */
        const val FUTURE_SKEW_GRACE_SEC = 2 * 3600L

        /** Unknown/missing ids resolve to the default so old rows keep working. */
        fun fromId(raw: String?): BridgeTimestampMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BRIDGED_TIME
    }
}

/**
 * Scraped snapshot of a public social profile or channel plus its latest posts.
 */
data class FacebookProfileData(
    val canonicalUrl: String,
    val pageId: String? = null,
    val name: String,
    val bio: String = "",
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val posts: List<FacebookPostData> = emptyList(),
)

/**
 * A video attached to a source post or pinned comment.
 *
 * Bridges used to publish only the video's **poster frame**, which is why every
 * bridged clip arrived on Nostr as a still picture. The actual playable media is
 * carried here instead, so it can be downloaded as video, compressed to 360p /
 * 50 MB and uploaded as `video/mp4`.
 *
 * [pageUrl] is preferred: yt-dlp resolves it to the real stream on any of the
 * 1,750+ supported sites. [directUrl] is a last-resort direct file. At least one
 * of the two is always set by the parsers.
 */
data class BridgeVideoAttachment(
    /** Permalink of the video (what gets handed to yt-dlp). */
    val pageUrl: String? = null,
    /** Direct `video/mp4` file URL, when the source exposes one without expiring tokens. */
    val directUrl: String? = null,
    /** Poster/thumbnail frame, re-hosted on Blossom and attached to the `imeta` tag. */
    val thumbnailUrl: String? = null,
    /** Duration when the source reports it, used to size the compression bitrate. */
    val durationSeconds: Long? = null,
    /** Width/height when known, so the note carries a correct `dim` tag. */
    val width: Int? = null,
    val height: Int? = null,
) {
    /** The URL yt-dlp should be given. */
    val downloadUrl: String?
        get() = pageUrl?.takeIf { it.startsWith("http") }
            ?: directUrl?.takeIf { it.startsWith("http") }

    val isUsable: Boolean get() = downloadUrl != null
}

/**
 * A pinned (or top) comment authored by the same Facebook account as the
 * bridged post (commonly used to share an article link, call-to-action, or
 * follow-up photo in the comments).
 */
data class FacebookPinnedCommentData(
    /** Stable deduplication key (comment ID or deterministic hash). */
    val fingerprint: String,
    /** Numeric or encoded Facebook comment identifier when present. */
    val commentId: String? = null,
    /** Author name reported on the comment. */
    val authorName: String = "",
    /** Author ID reported on the comment. */
    val authorId: String? = null,
    /** Unix timestamp in seconds when the comment was posted (0 if omitted). */
    val createdAtSec: Long = 0L,
    /** Comment body text. */
    val text: String = "",
    /** Clean external URLs extracted from comment text/ranges/attachments. */
    val extractedUrls: List<String> = emptyList(),
    /** Image URLs attached to the comment, in display order. */
    val imageUrls: List<String> = emptyList(),
    /** Videos attached to the comment, in display order. */
    val videos: List<BridgeVideoAttachment> = emptyList(),
    /** True when Facebook's payload explicitly marked this comment as pinned. */
    val isExplicitlyPinned: Boolean = false,
) {
    val hasPublishableContent: Boolean
        get() = text.isNotBlank() || extractedUrls.isNotEmpty() ||
            imageUrls.isNotEmpty() || videos.any { it.isUsable }
}

/**
 * One public Facebook post extracted from a profile/page timeline.
 */
data class FacebookPostData(
    /** Deterministic deduplication key stable across fetches. */
    val fingerprint: String,
    /** Numeric or pfbid post identifier when present in SSR JSON. */
    val postId: String? = null,
    /** Unix timestamp in seconds when the post was published on Facebook. */
    val createdAtSec: Long,
    /** Primary post text/caption (may be blank for photo-only or share-only posts). */
    val text: String = "",
    /** Original author name when this post shares another post. */
    val sharedAuthor: String? = null,
    /** Text of the shared/attached post, if any. */
    val sharedText: String? = null,
    /** Attached link title, if any. */
    val linkTitle: String? = null,
    /** Attached link domain, if any. */
    val linkDomain: String? = null,
    /** Attached external link URL when separate from post text (e.g. Bluesky/Mastodon link cards). */
    val linkUrl: String? = null,
    /** Content warning / spoiler text (e.g. Mastodon CW -> NIP-36 tag). */
    val contentWarning: String? = null,
    /** Permalink URL to the source post when known. */
    val permalinkUrl: String? = null,
    /** Image URLs attached to the post (album photos or single photo), in display order. */
    val imageUrls: List<String> = emptyList(),
    /**
     * Videos attached to the post, in display order.
     *
     * A video post's poster frame is **not** listed in [imageUrls]: publishing the
     * poster as a photo is exactly the bug that turned every bridged clip into a
     * still picture.
     */
    val videos: List<BridgeVideoAttachment> = emptyList(),
    /** Pinned/top comment authored by the same Facebook account, when detected. */
    val pinnedComment: FacebookPinnedCommentData? = null,
    /**
     * Title of a long-form (NIP-23) article. Only long-form sources set this.
     */
    val longFormTitle: String? = null,
    /**
     * Article body, already converted to the Markdown that `kind 30023` consumers
     * render. When this is set the post is published as an article, never as a
     * `kind 1` note, even if [text] is also present (it is then the standfirst).
     */
    val longFormBody: String? = null,
    /** Standfirst / subtitle, emitted as the NIP-23 `summary` tag. */
    val longFormSummary: String? = null,
) {
    /** True if the post carries any text, shared text, link, image or video worth publishing. */
    val hasPublishableContent: Boolean
        get() = text.isNotBlank() ||
            !sharedText.isNullOrBlank() ||
            !linkTitle.isNullOrBlank() ||
            imageUrls.isNotEmpty() ||
            videos.any { it.isUsable } ||
            !longFormBody.isNullOrBlank()

    /** True when this post should be published as a NIP-23 long-form article. */
    val isLongForm: Boolean get() = !longFormBody.isNullOrBlank() || !longFormTitle.isNullOrBlank()
}

/**
 * Controls how existing visible posts are handled when a bridge is first added.
 */
enum class BridgeInitialBackfill(val label: String, val limit: Int) {
    /** Mark currently visible posts as baseline; only publish new posts going forward. */
    FUTURE_ONLY("future only", 0),

    /** Immediately bridge the newest 1 post so you can verify it right away. */
    LATEST_ONE("latest 1", 1),

    /** Immediately bridge all currently visible recent posts (up to 5). */
    RECENT_ALL("recent (5)", 5),
}

/** What a [UploadedBridgeMedia] actually is. */
enum class BridgeMediaKind { IMAGE, VIDEO }

/**
 * Metadata of a photo or video downloaded from a social source and re-hosted on
 * Blossom.
 */
data class UploadedBridgeMedia(
    val url: String,
    val mime: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
    val width: Int? = null,
    val height: Int? = null,
    /** IMAGE or VIDEO — decides which NIP-92 `imeta` fields are emitted. */
    val kind: BridgeMediaKind = BridgeMediaKind.IMAGE,
    /** Playback length for videos, emitted as `duration` in the `imeta` tag. */
    val durationSeconds: Double? = null,
    /** Poster frame for a video, emitted as `image` in the same `imeta` tag. */
    val thumbnailUrl: String? = null,
    /** Blurhash of the poster frame, when available. */
    val blurhash: String? = null,
) {
    val isVideo: Boolean get() = kind == BridgeMediaKind.VIDEO
}

/**
 * Outcome of a single sync pass for one Facebook bridge.
 */
data class BridgeSyncResult(
    val bridgeId: Long,
    val postsPublished: Int = 0,
    val pinnedCommentsPublished: Int = 0,
    val mediaUploaded: Int = 0,
    val totalFetched: Int = 0,
    val error: String? = null,
) {
    val isSuccess: Boolean get() = error == null
}

/**
 * Progress step surfaced in the UI while creating a new bridge.
 */
enum class BridgeCreationStep(val label: String) {
    FETCHING_PROFILE("Fetching source profile & recent posts…"),
    UPLOADING_AVATAR("Uploading profile picture to Blossom…"),
    CREATING_ACCOUNT("Creating Nostr account & publishing profile…"),
    INITIAL_SYNC("Setting up post sync & alarm schedule…"),
}
