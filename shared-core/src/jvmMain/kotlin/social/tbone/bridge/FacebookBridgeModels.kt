package social.tbone.bridge

/**
 * Supported source platforms for T-Post's unified Social Bridges engine.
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
    MASTODON(
        id = "MASTODON",
        displayName = "Mastodon",
        shortTag = "FEDI",
        handlePrefix = "fedi/",
        inputLabel = "Mastodon / Fediverse handle or URL",
        inputPlaceholder = "e.g. @Gargron@mastodon.social",
        pinnedCommentLabel = "Bridge author self-replies (e.g. thread links)",
        sourceLinkLabel = "Append Fediverse post link to bridged notes",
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
    );

    companion object {
        fun fromId(raw: String?): BridgePlatform =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: FACEBOOK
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
) {
    /** True if the post carries any text, shared text, link, image or video worth publishing. */
    val hasPublishableContent: Boolean
        get() = text.isNotBlank() ||
            !sharedText.isNullOrBlank() ||
            !linkTitle.isNullOrBlank() ||
            imageUrls.isNotEmpty() ||
            videos.any { it.isUsable }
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
