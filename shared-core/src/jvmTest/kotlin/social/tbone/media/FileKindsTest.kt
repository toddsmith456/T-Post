package social.tbone.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The MEDIA gallery's glyph/sorting/formatting rules, tested on the JVM. */
class FileKindsTest {

    @Test
    fun `category comes from the MIME type when it is specific`() {
        assertEquals(FileCategory.IMAGE, FileKinds.categoryOf("image/png", "x.bin"))
        assertEquals(FileCategory.VIDEO, FileKinds.categoryOf("video/mp4", "x.bin"))
        assertEquals(FileCategory.AUDIO, FileKinds.categoryOf("audio/mpeg", "x.bin"))
        assertEquals(FileCategory.PDF, FileKinds.categoryOf("application/pdf", "x"))
        assertEquals(FileCategory.ARCHIVE, FileKinds.categoryOf("application/zip", "x"))
        assertEquals(
            FileCategory.APK,
            FileKinds.categoryOf("application/vnd.android.package-archive", "x"),
        )
        assertEquals(FileCategory.TEXT, FileKinds.categoryOf("text/plain", "notes.txt"))
        assertEquals(FileCategory.CODE, FileKinds.categoryOf("text/plain", "main.kt"))
    }

    @Test
    fun `category falls back to the extension when the MIME is generic`() {
        val octet = FileKinds.OCTET_STREAM
        assertEquals(FileCategory.ARCHIVE, FileKinds.categoryOf(octet, "backup.tar.gz"))
        assertEquals(FileCategory.PDF, FileKinds.categoryOf(octet, "invoice.pdf"))
        assertEquals(FileCategory.DOCUMENT, FileKinds.categoryOf(octet, "memo.docx"))
        assertEquals(FileCategory.SPREADSHEET, FileKinds.categoryOf(octet, "sheet.xlsx"))
        assertEquals(FileCategory.PRESENTATION, FileKinds.categoryOf(octet, "deck.pptx"))
        assertEquals(FileCategory.IMAGE, FileKinds.categoryOf(octet, "photo.HEiC"))
        assertEquals(FileCategory.CODE, FileKinds.categoryOf(null, "script.py"))
        assertEquals(FileCategory.GENERIC, FileKinds.categoryOf(null, "blob"))
    }

    @Test
    fun `only raster images get thumbnails`() {
        assertTrue(FileKinds.isThumbnailable("image/jpeg", "a.jpg"))
        assertTrue(FileKinds.isThumbnailable(null, "a.webp"))
        assertFalse(FileKinds.isThumbnailable("image/svg+xml", "logo.svg"))
        assertFalse(FileKinds.isThumbnailable("video/mp4", "clip.mp4"))
        assertFalse(FileKinds.isThumbnailable("application/pdf", "a.pdf"))
    }

    @Test
    fun `mime is never blank because blossom validates content-type`() {
        assertEquals("application/pdf", FileKinds.mimeFor(null, "a.pdf"))
        assertEquals("video/quicktime", FileKinds.mimeFor("", "a.mov"))
        assertEquals("image/heic", FileKinds.mimeFor(null, "a.heic"))
        assertEquals("image/heif", FileKinds.mimeFor(null, "photo.HEIF"))
        assertEquals(FileKinds.OCTET_STREAM, FileKinds.mimeFor(null, "a.unknownextension"))
        // A declared MIME always wins — it describes the bytes, not the name.
        assertEquals("image/heic", FileKinds.mimeFor("image/heic", "renamed.jpg"))
    }

    @Test
    fun `extension parsing handles paths, dots and case`() {
        assertEquals("pdf", FileKinds.extensionOf("Invoice.PDF"))
        assertEquals("kt", FileKinds.extensionOf("/data/user/0/app/Main.kt"))
        assertEquals("", FileKinds.extensionOf("noextension"))
        assertEquals("", FileKinds.extensionOf(null))
        assertEquals("gz", FileKinds.extensionOf("archive.tar.gz"))
    }
}
