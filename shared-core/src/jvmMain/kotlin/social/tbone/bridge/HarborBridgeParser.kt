package social.tbone.bridge

/**
 * Decodes the slice of the Polycentric Protocol v2 (FUTO Harbor) this bridge
 * reads — `FeedsService.GetIdentityFeed`, `ProfileService.GetProfile` and
 * `ServerService.GetInfo` responses — into the shared bridge models every
 * platform already flows through.
 *
 * Pure Kotlin on top of [HarborProto] (no android.*, no network here) so the
 * whole decode path is JVM-unit-tested against hand-built wire bytes.
 *
 * Field numbers mirror `protos/polycentric/v2` from futo-org/Harbor:
 *  - GetFeedResponse   { repeated EventBundle event_bundles = 1; ... }
 *  - EventBundle       { SignedEvent signed_event = 1; SerializedContent serialized_content = 2; ... }
 *  - SignedEvent       { bytes signature = 1; bytes event_bytes = 2; }
 *  - SerializedContent { bytes content_bytes = 1; }
 *  - Event             { EventKey key = 1; uint64 created_at = 7 /* ms */; }
 *  - EventKey          { int32 collection = 1; string identity = 2; PublicKey signed_by = 3; uint64 sequence = 4; }
 *  - PublicKey         { KeyType key_type = 1; bytes key = 2; }
 *  - Content           { oneof content_body { Post post = 2; ... ProfileUpdate profile_update = 7; } }
 *  - Post              { string text = 1; PostReply reply = 2; repeated ImageSet images = 3; repeated Link links = 5; }
 *  - ImageSet          { repeated Image images = 1; }   — variants of one image
 *  - Image             { Blob blob = 1; int32 width = 2; int32 height = 3; }
 *  - Blob              { ContentDigest digest = 1; string mime_type = 2; int64 size = 3; }
 *  - ContentDigest     { ContentDigestType type = 1; bytes value = 2; }  — SHA-256 of the blob
 *  - Link              { string title = 1; optional string description = 2; optional string image = 3; string url = 4; }
 *  - ProfileUpdate     { optional string name = 1; ImageSet avatar = 2; ImageSet banner = 3; optional string description = 4; }
 *  - ServerInfo        { ServerVersion version = 1; string cdn_url = 2; }
 */
object HarborBridgeParser {

    /** A decoded Harbor feed post, before mapping onto [FacebookPostData]. */
    data class HarborFeedPost(
        val identity: String,
        val signerHex: String,
        val sequence: Long,
        /** Unix **seconds**; 0 when the event carried no usable timestamp. */
        val createdAtSec: Long,
        val text: String,
        val imageUrls: List<String>,
        val linkTitle: String?,
        val linkUrl: String?,
        val isReply: Boolean,
    )

    /** A decoded Harbor profile (latest ProfileUpdate event). */
    data class HarborProfileData(
        val name: String?,
        val description: String?,
        val avatarUrl: String?,
        val bannerUrl: String?,
    )

    /** Cap so one link-heavy post can't balloon a bridged note. */
    const val MAX_IMAGES_PER_POST = 6

    // gRPC method paths (package polycentric.v2)
    const val METHOD_GET_IDENTITY_FEED = "/polycentric.v2.FeedsService/GetIdentityFeed"
    const val METHOD_GET_PROFILE = "/polycentric.v2.ProfileService/GetProfile"
    const val METHOD_GET_SERVER_INFO = "/polycentric.v2.ServerService/GetInfo"

    /** Feeds per fetch — matches what the other bridge platforms pull. */
    const val FEED_PAGE_LIMIT = 25

    // ── ServerInfo ───────────────────────────────────────────────────────────

    /**
     * Extracts `ServerInfo.cdn_url` — the base URL the server uses to resolve
     * HTTP assets (blobs/images). Null when absent; callers then fall back to
     * the gRPC server's own base URL (`GET /blob/{digest}` is served there too).
     */
    fun decodeServerInfoCdnUrl(getServerInfoResponse: ByteArray): String? {
        val r = HarborProto.Reader(getServerInfoResponse)
        while (true) {
            val (field, wire) = r.nextField() ?: return null
            if (field == 1 && wire == HarborProto.WIRE_LEN) {
                val info = HarborProto.Reader(r.readBytes())
                while (true) {
                    val (f, w) = info.nextField() ?: break
                    if (f == 2 && w == HarborProto.WIRE_LEN) {
                        return info.readString().trim().takeIf { it.isNotEmpty() }
                    }
                    info.skip(w)
                }
            } else {
                r.skip(wire)
            }
        }
    }

    // ── Identity feed ────────────────────────────────────────────────────────

    /**
     * Decodes a `GetFeedResponse` into feed posts. Events whose content is not
     * a `Post` (reactions, follows, deletes, …) are skipped — a feed bridge
     * mirrors posts, nothing else.
     */
    fun decodeFeedResponse(
        getFeedResponse: ByteArray,
        serverBaseUrl: String,
        cdnUrl: String?,
    ): List<HarborFeedPost> {
        val posts = mutableListOf<HarborFeedPost>()
        val r = HarborProto.Reader(getFeedResponse)
        while (true) {
            val (field, wire) = r.nextField() ?: break
            if (field == 1 && wire == HarborProto.WIRE_LEN) {
                decodePostBundle(r.readBytes(), serverBaseUrl, cdnUrl)?.let { posts += it }
            } else {
                r.skip(wire)
            }
        }
        return posts
    }

    /** Encodes a `GetIdentityFeedRequest { identity = 1; page_params { limit } }`. */
    fun encodeGetIdentityFeedRequest(identity: String, limit: Int = FEED_PAGE_LIMIT): ByteArray =
        HarborProto.writer {
            writeString(1, identity)
            writeMessage(2) { writeInt32(1, limit) }
        }

    /** Encodes a `GetProfileRequest { identity = 1 }`. */
    fun encodeGetProfileRequest(identity: String): ByteArray =
        HarborProto.writer { writeString(1, identity) }

    /** Encodes an empty `GetServerInfoRequest {}`. */
    fun encodeGetServerInfoRequest(): ByteArray = HarborProto.writer { }

    // ── Profile ──────────────────────────────────────────────────────────────

    /**
     * Decodes a `GetProfileResponse` — the latest `ProfileUpdate` events —
     * into name/bio/avatar/banner. Returns null when the identity has no
     * readable profile event.
     */
    fun decodeProfileResponse(
        getProfileResponse: ByteArray,
        serverBaseUrl: String,
        cdnUrl: String?,
    ): HarborProfileData? {
        val r = HarborProto.Reader(getProfileResponse)
        var fallback: HarborProfileData? = null
        while (true) {
            val (field, wire) = r.nextField() ?: break
            if (field == 1 && wire == HarborProto.WIRE_LEN) {
                val profile = decodeProfileUpdateBundle(r.readBytes(), serverBaseUrl, cdnUrl)
                if (profile != null) {
                    // The server lists the newest profile event first; keep the
                    // first complete one but remember a partial one as fallback.
                    if (profile.name != null || profile.description != null ||
                        profile.avatarUrl != null || profile.bannerUrl != null
                    ) {
                        return profile
                    }
                    fallback = fallback ?: profile
                }
            } else {
                r.skip(wire)
            }
        }
        return fallback
    }

    // ── Bundle / content decoding ────────────────────────────────────────────

    /**
     * Splits an [HarborProto.EventBundle] into its signed Event header and its
     * serialized Content, then maps a feed `Post`.
     */
    private fun decodePostBundle(
        bundleBytes: ByteArray,
        serverBaseUrl: String,
        cdnUrl: String?,
    ): HarborFeedPost? {
        val (eventBytes, contentBytes) = splitBundle(bundleBytes) ?: return null

        // Event header: identity, signer, sequence, created_at (ms).
        var identity = ""
        var signerHex = ""
        var sequence = -1L
        var createdAtSec = 0L
        HarborProto.Reader(eventBytes).let { er ->
            var keyBytes: ByteArray? = null
            while (true) {
                val (f, w) = er.nextField() ?: break
                when {
                    f == 1 && w == HarborProto.WIRE_LEN -> keyBytes = er.readBytes()
                    f == 7 && w == HarborProto.WIRE_VARINT ->
                        createdAtSec = (er.readVarint() / 1000L).takeIf { it > 0L } ?: 0L
                    else -> er.skip(w)
                }
            }
            keyBytes?.let { kb ->
                var signedByBytes: ByteArray? = null
                HarborProto.Reader(kb).let { kr ->
                    while (true) {
                        val (f, w) = kr.nextField() ?: break
                        when {
                            f == 2 && w == HarborProto.WIRE_LEN -> identity = kr.readString()
                            f == 3 && w == HarborProto.WIRE_LEN -> signedByBytes = kr.readBytes()
                            f == 4 && w == HarborProto.WIRE_VARINT -> sequence = kr.readVarint()
                            else -> kr.skip(w)
                        }
                    }
                }
                signedByBytes?.let { sb ->
                    HarborProto.Reader(sb).let { sr ->
                        while (true) {
                            val (f, w) = sr.nextField() ?: break
                            if (f == 2 && w == HarborProto.WIRE_LEN) signerHex = sr.readBytes().toHex()
                            else sr.skip(w)
                        }
                    }
                }
            }
        }
        if (identity.isEmpty() || sequence < 0L) return null

        // Content: Post body (field 2). Anything else is not a feed post.
        var sawPost = false
        var text = ""
        var isReply = false
        val imageUrls = mutableListOf<String>()
        var linkTitle: String? = null
        var linkUrl: String? = null
        val content = HarborProto.Reader(contentBytes)
        while (true) {
            val (f, w) = content.nextField() ?: break
            if (f == 2 && w == HarborProto.WIRE_LEN) {
                sawPost = true
                HarborProto.Reader(content.readBytes()).let { pr ->
                    while (true) {
                        val (pf, pw) = pr.nextField() ?: break
                        when {
                            pf == 1 && pw == HarborProto.WIRE_LEN -> text = pr.readString()
                            pf == 2 && pw == HarborProto.WIRE_LEN -> {
                                isReply = true
                                pr.skip(pw)
                            }
                            pf == 3 && pw == HarborProto.WIRE_LEN ->
                                decodeLargestImage(pr.readBytes(), serverBaseUrl, cdnUrl)
                                    ?.takeIf { imageUrls.size < MAX_IMAGES_PER_POST }
                                    ?.let { imageUrls += it }
                            pf == 5 && pw == HarborProto.WIRE_LEN -> {
                                var title: String? = null
                                var url: String? = null
                                HarborProto.Reader(pr.readBytes()).let { lr ->
                                    while (true) {
                                        val (lf, lw) = lr.nextField() ?: break
                                        when {
                                            lf == 1 && lw == HarborProto.WIRE_LEN -> title = lr.readString()
                                            lf == 4 && lw == HarborProto.WIRE_LEN -> url = lr.readString()
                                            else -> lr.skip(lw)
                                        }
                                    }
                                }
                                if (url != null && linkUrl == null) {
                                    linkUrl = url
                                    linkTitle = title?.takeIf { it.isNotBlank() }
                                }
                            }
                            else -> pr.skip(pw)
                        }
                    }
                }
            } else {
                content.skip(w)
            }
        }

        // No Post in the Content oneof (reaction, follow, delete, …) — the
        // feed bridge mirrors posts only, so such bundles are skipped.
        if (!sawPost) return null

        return HarborFeedPost(
            identity = identity,
            signerHex = signerHex,
            sequence = sequence,
            createdAtSec = createdAtSec,
            text = text,
            imageUrls = imageUrls,
            linkTitle = linkTitle,
            linkUrl = linkUrl,
            isReply = isReply,
        )
    }

    /** Decodes a bundle whose Content is a `ProfileUpdate` (field 7). */
    private fun decodeProfileUpdateBundle(
        bundleBytes: ByteArray,
        serverBaseUrl: String,
        cdnUrl: String?,
    ): HarborProfileData? {
        val (_, contentBytes) = splitBundle(bundleBytes) ?: return null
        var name: String? = null
        var description: String? = null
        var avatarUrl: String? = null
        var bannerUrl: String? = null
        val content = HarborProto.Reader(contentBytes)
        while (true) {
            val (f, w) = content.nextField() ?: break
            if (f == 7 && w == HarborProto.WIRE_LEN) {
                HarborProto.Reader(content.readBytes()).let { pr ->
                    while (true) {
                        val (pf, pw) = pr.nextField() ?: break
                        when {
                            pf == 1 && pw == HarborProto.WIRE_LEN ->
                                name = pr.readString().takeIf { it.isNotBlank() } ?: name
                            pf == 2 && pw == HarborProto.WIRE_LEN ->
                                avatarUrl = avatarUrl ?: decodeLargestImage(pr.readBytes(), serverBaseUrl, cdnUrl)
                            pf == 3 && pw == HarborProto.WIRE_LEN ->
                                bannerUrl = bannerUrl ?: decodeLargestImage(pr.readBytes(), serverBaseUrl, cdnUrl)
                            pf == 4 && pw == HarborProto.WIRE_LEN ->
                                description = pr.readString().takeIf { it.isNotBlank() } ?: description
                            else -> pr.skip(pw)
                        }
                    }
                }
            } else {
                content.skip(w)
            }
        }
        if (name == null && description == null && avatarUrl == null && bannerUrl == null) return null
        return HarborProfileData(name, description, avatarUrl, bannerUrl)
    }

    /**
     * Pulls `signed_event.event_bytes` (field 1 → 2) and
     * `serialized_content.content_bytes` (field 2 → 1) out of an EventBundle.
     */
    private fun splitBundle(bundleBytes: ByteArray): Pair<ByteArray, ByteArray>? {
        var eventBytes: ByteArray? = null
        var contentBytes: ByteArray? = null
        val r = HarborProto.Reader(bundleBytes)
        while (true) {
            val (field, wire) = r.nextField() ?: break
            when {
                field == 1 && wire == HarborProto.WIRE_LEN -> {
                    val se = HarborProto.Reader(r.readBytes())
                    while (true) {
                        val (f, w) = se.nextField() ?: break
                        if (f == 2 && w == HarborProto.WIRE_LEN) eventBytes = se.readBytes()
                        else se.skip(w)
                    }
                }
                field == 2 && wire == HarborProto.WIRE_LEN -> {
                    val sc = HarborProto.Reader(r.readBytes())
                    while (true) {
                        val (f, w) = sc.nextField() ?: break
                        if (f == 1 && w == HarborProto.WIRE_LEN) contentBytes = sc.readBytes()
                        else sc.skip(w)
                    }
                }
                else -> r.skip(wire)
            }
        }
        val event = eventBytes ?: return null
        val content = contentBytes ?: return null
        return event to content
    }

    /**
     * An `ImageSet` is the variants of one image; the bridge re-hosts the
     * largest variant. Returns the resolvable `GET /blob/{digest}` URL.
     */
    private fun decodeLargestImage(
        imageSetBytes: ByteArray,
        serverBaseUrl: String,
        cdnUrl: String?,
    ): String? {
        var bestUrl: String? = null
        var bestArea = -1L
        val r = HarborProto.Reader(imageSetBytes)
        while (true) {
            val (field, wire) = r.nextField() ?: break
            if (field == 1 && wire == HarborProto.WIRE_LEN) {
                var width = 0L
                var height = 0L
                var digest: ByteArray? = null
                val img = HarborProto.Reader(r.readBytes())
                while (true) {
                    val (f, w) = img.nextField() ?: break
                    when {
                        f == 1 && w == HarborProto.WIRE_LEN -> {
                            val blob = HarborProto.Reader(img.readBytes())
                            while (true) {
                                val (bf, bw) = blob.nextField() ?: break
                                if (bf == 1 && bw == HarborProto.WIRE_LEN) {
                                    val cd = HarborProto.Reader(blob.readBytes())
                                    while (true) {
                                        val (cf, cw) = cd.nextField() ?: break
                                        if (cf == 2 && cw == HarborProto.WIRE_LEN) digest = cd.readBytes()
                                        else cd.skip(cw)
                                    }
                                } else {
                                    blob.skip(bw)
                                }
                            }
                        }
                        f == 2 && w == HarborProto.WIRE_VARINT -> width = img.readVarint()
                        f == 3 && w == HarborProto.WIRE_VARINT -> height = img.readVarint()
                        else -> img.skip(w)
                    }
                }
                val url = blobUrl(serverBaseUrl, cdnUrl, digest)
                if (url != null) {
                    val area = width * height
                    if (area > bestArea) {
                        bestArea = area
                        bestUrl = url
                    }
                }
            } else {
                r.skip(wire)
            }
        }
        return bestUrl
    }

    /**
     * Resolves a blob digest to its HTTP URL. Harbor servers serve uploaded
     * blobs at `GET /blob/{sha256-hex}`; when the server published a
     * `cdn_url` in its `ServerInfo`, that base wins.
     */
    fun blobUrl(serverBaseUrl: String, cdnUrl: String?, digest: ByteArray?): String? {
        if (digest == null || digest.isEmpty()) return null
        val hex = digest.toHex()
        val base = (cdnUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: serverBaseUrl.trim()).trimEnd('/')
        if (base.isEmpty()) return null
        return "$base/blob/$hex"
    }

    // ── Mapping onto the shared bridge model ─────────────────────────────────

    /**
     * Maps decoded feed posts onto [FacebookPostData] — the model every bridge
     * platform already flows through, so media re-hosting, dedup, backfill and
     * publishing all work unchanged.
     */
    fun toBridgePosts(
        posts: List<HarborFeedPost>,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): List<social.tbone.bridge.FacebookPostData> = posts.mapNotNull { p ->
        val post = social.tbone.bridge.FacebookPostData(
            fingerprint = "harbor-${p.identity.take(16)}-${p.signerHex.take(10)}-${p.sequence}",
            postId = p.sequence.toString(),
            createdAtSec = p.createdAtSec.takeIf { it in 1..(nowSec + social.tbone.bridge.BridgeTimestampMode.FUTURE_SKEW_GRACE_SEC) } ?: 0L,
            text = p.text,
            permalinkUrl = null, // the Polycentric Protocol has no stable web permalink yet
            imageUrls = p.imageUrls,
            linkTitle = p.linkTitle,
            linkUrl = p.linkUrl,
            linkDomain = p.linkUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() },
        )
        post.takeIf { it.hasPublishableContent }
    }
}

private fun ByteArray.toHex(): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        out.append(digits[v ushr 4]).append(digits[v and 0x0F])
    }
    return out.toString()
}