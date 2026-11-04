package social.tbone.media

import org.junit.Assert.assertEquals
import org.junit.Test
import social.tbone.db.BlossomBlobEntity

/** Sorting and formatting — the file-manager behaviour the MEDIA tab promises. */
class MediaSortTest {

    private fun blob(
        id: Long,
        name: String,
        size: Long,
        createdAt: Long,
        mime: String = "application/octet-stream",
        server: String = "https://nostr.download",
    ) = BlossomBlobEntity(
        id = id,
        accountPubkey = "pk",
        url = "$server/$id",
        server = server,
        sha256 = "hash$id",
        name = name,
        mime = mime,
        size = size,
        extension = FileKinds.extensionOf(name),
        createdAt = createdAt,
    )

    private val files = listOf(
        blob(1, "zeta.png", 900, 100, "image/png"),
        blob(2, "alpha.pdf", 5_000, 300, "application/pdf"),
        blob(3, "mike.zip", 100, 200, "application/zip"),
    )

    @Test
    fun `date sorting is newest first by default and flips on request`() {
        assertEquals(
            listOf("alpha.pdf", "mike.zip", "zeta.png"),
            MediaSorter.apply(files, MediaSort.DATE, descending = true).map { it.name },
        )
        assertEquals(
            listOf("zeta.png", "mike.zip", "alpha.pdf"),
            MediaSorter.apply(files, MediaSort.DATE, descending = false).map { it.name },
        )
    }

    @Test
    fun `size sorting puts the biggest file first`() {
        assertEquals(
            listOf("alpha.pdf", "zeta.png", "mike.zip"),
            MediaSorter.apply(files, MediaSort.SIZE, descending = true).map { it.name },
        )
    }

    @Test
    fun `name sorting is case insensitive`() {
        val mixed = files + blob(4, "Beta.txt", 1, 50)
        assertEquals(
            listOf("alpha.pdf", "Beta.txt", "mike.zip", "zeta.png"),
            MediaSorter.apply(mixed, MediaSort.NAME, descending = false).map { it.name },
        )
    }

    @Test
    fun `type sorting groups by file kind and keeps names ordered inside a group`() {
        val typed = files + blob(4, "another.png", 1, 10, "image/png")
        val ordered = MediaSorter.apply(typed, MediaSort.TYPE, descending = false).map { it.name }
        // Category order is IMG → PDF → ZIP, names ascending inside a group.
        assertEquals(listOf("another.png", "zeta.png", "alpha.pdf", "mike.zip"), ordered)
    }

    @Test
    fun `formatting a byte size never shows a raw long`() {
        assertEquals("0 B", MediaFormat.bytes(0))
        assertEquals("999 B", MediaFormat.bytes(999))
        assertEquals("1 KB", MediaFormat.bytes(1024))
        assertEquals("1.5 KB", MediaFormat.bytes(1536))
        assertEquals("1 MB", MediaFormat.bytes(1024 * 1024))
        assertEquals("1.4 MB", MediaFormat.bytes(1_468_006))
        assertEquals("2.5 GB", MediaFormat.bytes(2_684_354_560))
    }

    @Test
    fun `host strips the scheme for compact rows`() {
        assertEquals("cdn.nostrcheck.me", MediaFormat.host("https://cdn.nostrcheck.me"))
        assertEquals("nostr.download", MediaFormat.host("https://nostr.download/"))
    }

    @Test
    fun `age is human up to a month and a plain date after`() {
        val now = 1_700_000_000_000L
        assertEquals("just now", MediaFormat.age(now - 10_000, now))
        assertEquals("5 m ago", MediaFormat.age(now - 5 * 60_000, now))
        assertEquals("3 h ago", MediaFormat.age(now - 3 * 3_600_000, now))
        assertEquals("2 d ago", MediaFormat.age(now - 2 * 86_400_000, now))
        assertEquals(MediaFormat.date(now - 40L * 86_400_000), MediaFormat.age(now - 40L * 86_400_000, now))
    }
}
