package social.tbone.schedule

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.tbone.db.ScheduledNoteEntity
import social.tbone.nostr.EventKind
import social.tbone.nostr.Nip88

class ScheduledNoteEventBuilderTest {

    @Test
    fun buildsKind1ScheduledNoteWithHashtagsCwAndClientTag() {
        val bundle = ScheduledNoteEventBuilder.buildDraftTags(
            content = "Hello #Nostr world! https://blossom.band/abc.jpg",
            extraHashtags = listOf("privacy", "#nostr"),
            contentWarning = "spoilers",
        )
        assertEquals(EventKind.TEXT_NOTE, bundle.eventKind)

        val entity = ScheduledNoteEntity(
            id = 1L,
            mode = ScheduledNoteEntity.MODE_SCHEDULED,
            accountPubkey = "1".repeat(64),
            content = "Hello #Nostr world! https://blossom.band/abc.jpg",
            tagsJson = bundle.tagsJson,
            eventKind = bundle.eventKind,
            scheduledAtMillis = 1_800_000_000_000L,
        )

        val event = ScheduledNoteEventBuilder.buildUnsignedEvent(entity, nowSec = 1_800_000_000L)
        assertEquals(EventKind.TEXT_NOTE, event.kind)
        assertEquals(1_800_000_000L, event.createdAt)
        val tagKeys = event.tags.map { it[0].jsonPrimitive.content }
        assertTrue("content-warning" in tagKeys)
        assertTrue("client" in tagKeys)
        val tValues = event.tags.filter { it[0].jsonPrimitive.content == "t" }.map { it[1].jsonPrimitive.content }
        assertEquals(listOf("nostr", "privacy"), tValues)

        val extras = ScheduledNoteEventBuilder.parseDraftExtras(entity)
        assertEquals("spoilers", extras.contentWarning)
        assertEquals(listOf("privacy"), extras.extraHashtags)
        assertFalse(extras.pollEnabled)
    }

    @Test
    fun buildsNip88PollNoteAndRoundTripsExtras() {
        val bundle = ScheduledNoteEventBuilder.buildDraftTags(
            content = "Best protocol?",
            pollEnabled = true,
            pollOptions = listOf("Nostr", "Blossom", "Both"),
            pollMultiple = true,
        )
        assertEquals(EventKind.POLL, bundle.eventKind)

        val entity = ScheduledNoteEntity(
            id = 2L,
            mode = ScheduledNoteEntity.MODE_DEAD_MAN_SWITCH,
            accountPubkey = "2".repeat(64),
            content = "Best protocol?",
            tagsJson = bundle.tagsJson,
            eventKind = bundle.eventKind,
        )
        val event = ScheduledNoteEventBuilder.buildUnsignedEvent(entity, nowSec = 1_800_000_050L, includeClientTag = false)
        assertEquals(EventKind.POLL, event.kind)
        val pollType = event.tags.first { it[0].jsonPrimitive.content == "polltype" }[1].jsonPrimitive.content
        assertEquals(Nip88.PollType.MULTIPLECHOICE.name.lowercase(), pollType)

        val extras = ScheduledNoteEventBuilder.parseDraftExtras(entity)
        assertTrue(extras.pollEnabled)
        assertTrue(extras.pollMultiple)
        assertEquals(listOf("Nostr", "Blossom", "Both"), extras.pollOptions)
    }

    @Test
    fun formatsCountdownAndIntervalsCleanly() {
        assertEquals("due now", ScheduledNoteEventBuilder.formatCountdown(0L))
        assertEquals("45m", ScheduledNoteEventBuilder.formatCountdown(45 * 60_000L))
        assertEquals("2d 3h 15m", ScheduledNoteEventBuilder.formatCountdown(((2 * 24 + 3) * 60 + 15) * 60_000L))
        assertEquals("12h", ScheduledNoteEventBuilder.formatIntervalHours(12))
        assertEquals("1 day", ScheduledNoteEventBuilder.formatIntervalHours(24))
        assertEquals("7 days", ScheduledNoteEventBuilder.formatIntervalHours(168))
        assertEquals("1d 12h", ScheduledNoteEventBuilder.formatIntervalHours(36))
    }
}
