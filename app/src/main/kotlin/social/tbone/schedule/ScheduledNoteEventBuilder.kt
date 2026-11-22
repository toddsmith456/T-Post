package social.tbone.schedule

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import social.tbone.db.ScheduledNoteEntity
import social.tbone.nostr.EventKind
import social.tbone.nostr.Nip88
import social.tbone.nostr.UnsignedEvent
import social.tbone.util.LinkCleaner

/**
 * Pure-Kotlin builder & serializer for Scheduled Notes and Dead Man's Switch
 * notes (no android.* dependencies so every case is JVM unit-tested).
 */
object ScheduledNoteEventBuilder {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val HASHTAG_REGEX = Regex("""(?<![A-Za-z0-9_])#([A-Za-z0-9_]{1,64})""")

    data class DraftTagBundle(
        val eventKind: Int,
        val tagsJson: String,
    )

    data class ParsedDraftExtras(
        val contentWarning: String = "",
        val extraHashtags: List<String> = emptyList(),
        val pollEnabled: Boolean = false,
        val pollOptions: List<String> = listOf("", ""),
        val pollMultiple: Boolean = false,
    )

    /**
     * Builds the canonical tag list and event kind for a draft composed in the
     * Scheduled Notes / Dead Man's Switch writer.
     */
    fun buildDraftTags(
        content: String,
        extraHashtags: List<String> = emptyList(),
        contentWarning: String = "",
        pollEnabled: Boolean = false,
        pollOptions: List<String> = emptyList(),
        pollMultiple: Boolean = false,
    ): DraftTagBundle {
        val tags = mutableListOf<JsonArray>()
        val validPollOptions = if (pollEnabled) {
            pollOptions.map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        val isPoll = validPollOptions.size >= 2

        if (isPoll) {
            validPollOptions.forEachIndexed { idx, opt ->
                tags += JsonArray(listOf(JsonPrimitive("option"), JsonPrimitive("opt_${idx + 1}"), JsonPrimitive(opt)))
            }
            tags += JsonArray(
                listOf(
                    JsonPrimitive("polltype"),
                    JsonPrimitive(
                        if (pollMultiple) Nip88.PollType.MULTIPLECHOICE.name.lowercase()
                        else Nip88.PollType.SINGLECHOICE.name.lowercase(),
                    ),
                ),
            )
        }

        val cw = contentWarning.trim()
        if (cw.isNotEmpty()) {
            tags += JsonArray(listOf(JsonPrimitive("content-warning"), JsonPrimitive(cw)))
        }

        val seenTags = LinkedHashSet<String>()
        HASHTAG_REGEX.findAll(content).forEach { m ->
            seenTags += m.groupValues[1].lowercase()
        }
        extraHashtags.forEach { raw ->
            val cleaned = raw.trim().trimStart('#').lowercase()
            if (cleaned.isNotEmpty()) seenTags += cleaned
        }
        seenTags.forEach { t ->
            tags += JsonArray(listOf(JsonPrimitive("t"), JsonPrimitive(t)))
        }

        val encoded = json.encodeToString(JsonArray(tags))
        return DraftTagBundle(
            eventKind = if (isPoll) EventKind.POLL else EventKind.TEXT_NOTE,
            tagsJson = encoded,
        )
    }

    /** Reconstructs CW, hashtags, and poll options when editing a saved note. */
    fun parseDraftExtras(entity: ScheduledNoteEntity): ParsedDraftExtras {
        val tagArrays = decodeTags(entity.tagsJson)
        var cw = ""
        val extraHashtags = mutableListOf<String>()
        val pollOptions = mutableListOf<String>()
        var pollMultiple = false

        val inlineTags = HASHTAG_REGEX.findAll(entity.content).map { it.groupValues[1].lowercase() }.toSet()

        for (arr in tagArrays) {
            if (arr.size < 2) continue
            val key = arr[0].jsonPrimitive.content
            when (key) {
                "content-warning" -> cw = arr[1].jsonPrimitive.content
                "t" -> {
                    val t = arr[1].jsonPrimitive.content.lowercase()
                    if (t !in inlineTags) extraHashtags += t
                }
                "option" -> if (arr.size >= 3) pollOptions += arr[2].jsonPrimitive.content
                "polltype" -> pollMultiple = arr[1].jsonPrimitive.content.equals(Nip88.PollType.MULTIPLECHOICE.name, ignoreCase = true)
            }
        }
        val isPoll = entity.eventKind == EventKind.POLL && pollOptions.size >= 2
        return ParsedDraftExtras(
            contentWarning = cw,
            extraHashtags = extraHashtags,
            pollEnabled = isPoll,
            pollOptions = if (isPoll) pollOptions else listOf("", ""),
            pollMultiple = pollMultiple,
        )
    }

    /**
     * Converts a stored [ScheduledNoteEntity] into an [UnsignedEvent] stamped
     * with the actual publish time [nowSec].
     */
    fun buildUnsignedEvent(
        entity: ScheduledNoteEntity,
        nowSec: Long = System.currentTimeMillis() / 1000L,
        includeClientTag: Boolean = true,
    ): UnsignedEvent {
        val cleanedContent = LinkCleaner.cleanUrlsInText(entity.content).trim()
        val tags = decodeTags(entity.tagsJson).toMutableList()
        if (includeClientTag && tags.none { it.isNotEmpty() && it[0].jsonPrimitive.content == "client" }) {
            tags += JsonArray(listOf(JsonPrimitive("client"), JsonPrimitive("T-Post")))
        }
        return UnsignedEvent(
            pubkey = entity.accountPubkey,
            createdAt = nowSec,
            kind = entity.eventKind,
            tags = tags,
            content = cleanedContent,
        )
    }

    fun decodeTags(tagsJson: String): List<JsonArray> = runCatching {
        json.parseToJsonElement(tagsJson).jsonArray.mapNotNull { it as? JsonArray }
    }.getOrDefault(emptyList())

    /** Formats a positive millisecond duration as a compact human countdown (e.g. `2d 5h 14m`). */
    fun formatCountdown(remainingMillis: Long): String {
        if (remainingMillis <= 0L) return "due now"
        val totalMinutes = (remainingMillis + 59_999L) / 60_000L
        val days = totalMinutes / (24 * 60)
        val hours = (totalMinutes % (24 * 60)) / 60
        val mins = totalMinutes % 60
        return buildString {
            if (days > 0) append("${days}d ")
            if (hours > 0 || days > 0) append("${hours}h ")
            append("${mins}m")
        }.trim()
    }

    /** Formats an inactivity interval in hours nicely (e.g. `72h` → `3 days`). */
    fun formatIntervalHours(hours: Int): String = when {
        hours < 24 -> "${hours}h"
        hours % 24 == 0 -> {
            val d = hours / 24
            if (d == 1) "1 day" else "$d days"
        }
        else -> "${hours / 24}d ${hours % 24}h"
    }
}
