package social.tbone.bridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import social.tbone.nostr.EventKind
import social.tbone.nostr.UnsignedEvent

/**
 * Converts a scraped [FacebookPostData] plus its Blossom-hosted media into a
 * ready-to-sign Nostr kind-1 [UnsignedEvent].
 *
 * Pure Kotlin (no android.* dependencies) so formatting, NIP-92 `imeta` tags,
 * NIP-12 `#hashtag` tags, and timestamp bounds are all JVM unit-tested.
 */
object FacebookBridgeNoteBuilder {

    private val HASHTAG_REGEX = Regex("""(?:^|\s)#([A-Za-z0-9_]{2,50})""")
    private const val MAX_BACKDATE_SEC = 24L * 3600L

    fun buildNote(
        pubkey: String,
        post: FacebookPostData,
        uploadedMedia: List<UploadedBridgeMedia>,
        includeSourceLink: Boolean = false,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): UnsignedEvent {
        val parts = mutableListOf<String>()

        val primaryText = post.text.trim()
        if (primaryText.isNotEmpty()) {
            parts += primaryText
        }

        val sharedText = post.sharedText?.trim().orEmpty()
        if (sharedText.isNotEmpty() && !primaryText.contains(sharedText.take(40), ignoreCase = true)) {
            val header = post.sharedAuthor?.trim()?.takeIf { it.isNotEmpty() }?.let { "Shared from $it:" }
            parts += if (header != null) "$header\n$sharedText" else sharedText
        }

        val linkTitle = post.linkTitle?.trim().orEmpty()
        val linkDomain = post.linkDomain?.trim().orEmpty()
        if (linkTitle.isNotEmpty() && !primaryText.contains(linkTitle, ignoreCase = true)) {
            parts += if (linkDomain.isNotEmpty()) "$linkTitle ($linkDomain)" else linkTitle
        }

        if (uploadedMedia.isNotEmpty()) {
            parts += uploadedMedia.joinToString("\n") { it.url }
        }

        if (includeSourceLink && !post.permalinkUrl.isNullOrBlank()) {
            parts += post.permalinkUrl
        }

        val content = parts.joinToString("\n\n").trim()

        val tags = mutableListOf<JsonArray>()

        // NIP-92 imeta tags for every Blossom-hosted image so Nostr clients can
        // size and verify media cleanly.
        for (media in uploadedMedia) {
            val fields = mutableListOf("imeta", "url ${media.url}", "m ${media.mime}")
            if (media.sha256.isNotBlank()) fields += "x ${media.sha256}"
            if (media.sizeBytes > 0L) fields += "size ${media.sizeBytes}"
            if (media.width != null && media.height != null && media.width > 0 && media.height > 0) {
                fields += "dim ${media.width}x${media.height}"
            }
            tags += JsonArray(fields.map { JsonPrimitive(it) })
        }

        // NIP-12 hashtag tags extracted from the text.
        val seenTags = LinkedHashSet<String>()
        for (m in HASHTAG_REGEX.findAll(content)) {
            val tag = m.groupValues[1].lowercase()
            if (seenTags.add(tag)) {
                tags += JsonArray(listOf(JsonPrimitive("t"), JsonPrimitive(tag)))
            }
        }

        // Preserve exact Facebook timestamp for fresh posts within the last 24h
        // so relays accept the event while chronological order is maintained.
        val createdAt = when {
            post.createdAtSec in (nowSec - MAX_BACKDATE_SEC)..nowSec -> post.createdAtSec
            else -> nowSec
        }

        return UnsignedEvent(
            pubkey = pubkey,
            createdAt = createdAt,
            kind = EventKind.TEXT_NOTE,
            tags = tags,
            content = content,
        )
    }
}
