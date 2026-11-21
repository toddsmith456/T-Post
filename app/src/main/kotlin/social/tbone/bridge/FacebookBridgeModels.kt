package social.tbone.bridge

/**
 * Scraped snapshot of a public Facebook profile or page plus its latest posts.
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
    /** Permalink URL to the Facebook post when known. */
    val permalinkUrl: String? = null,
    /** Image URLs attached to the post (album photos or single photo), in display order. */
    val imageUrls: List<String> = emptyList(),
) {
    /** True if the post carries any text, shared text, link, or image worth publishing. */
    val hasPublishableContent: Boolean
        get() = text.isNotBlank() ||
            !sharedText.isNullOrBlank() ||
            !linkTitle.isNullOrBlank() ||
            imageUrls.isNotEmpty()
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

/**
 * Metadata of an image downloaded from Facebook and re-hosted on Blossom.
 */
data class UploadedBridgeMedia(
    val url: String,
    val mime: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
    val width: Int? = null,
    val height: Int? = null,
)

/**
 * Outcome of a single sync pass for one Facebook bridge.
 */
data class BridgeSyncResult(
    val bridgeId: Long,
    val postsPublished: Int = 0,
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
    FETCHING_PROFILE("Fetching Facebook profile…"),
    UPLOADING_AVATAR("Uploading profile picture to Blossom…"),
    CREATING_ACCOUNT("Creating Nostr account & publishing profile…"),
    INITIAL_SYNC("Setting up post sync & alarm schedule…"),
}
