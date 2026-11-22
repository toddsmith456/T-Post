package social.tbone.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FacebookUrlNormalizerTest {

    @Test
    fun normalizesBareHandlesAndAtHandles() {
        assertEquals("https://www.facebook.com/NASA", FacebookUrlNormalizer.normalize("NASA"))
        assertEquals("https://www.facebook.com/zuck", FacebookUrlNormalizer.normalize("@zuck"))
        assertEquals("https://www.facebook.com/profile.php?id=100044561550831", FacebookUrlNormalizer.normalize("100044561550831"))
    }

    @Test
    fun normalizesMobileDesktopAndShortDomains() {
        assertEquals("https://www.facebook.com/NASA", FacebookUrlNormalizer.normalize("https://m.facebook.com/NASA/posts?ref=bookmarks"))
        assertEquals("https://www.facebook.com/NASA", FacebookUrlNormalizer.normalize("mbasic.facebook.com/NASA/"))
        assertEquals("https://www.facebook.com/NASA", FacebookUrlNormalizer.normalize("fb.com/NASA"))
        assertEquals("https://www.facebook.com/NASA", FacebookUrlNormalizer.normalize("https://web.facebook.com/pg/NASA/posts/"))
    }

    @Test
    fun normalizesProfilePhpAndPeopleUrls() {
        assertEquals(
            "https://www.facebook.com/profile.php?id=4",
            FacebookUrlNormalizer.normalize("https://www.facebook.com/profile.php?id=4&sk=about"),
        )
        assertEquals(
            "https://www.facebook.com/profile.php?id=100080376596424",
            FacebookUrlNormalizer.normalize("https://www.facebook.com/people/Meta/100080376596424/"),
        )
    }

    @Test
    fun rejectsNonFacebookAndInvalidInputs() {
        assertNull(FacebookUrlNormalizer.normalize(""))
        assertNull(FacebookUrlNormalizer.normalize("   "))
        assertNull(FacebookUrlNormalizer.normalize("https://example.com/user"))
        assertNull(FacebookUrlNormalizer.normalize("https://www.facebook.com/login"))
        assertNull(FacebookUrlNormalizer.normalize("https://www.facebook.com/profile.php"))
        assertNull(FacebookUrlNormalizer.normalize("twitter.com"))
    }

    @Test
    fun extractsReadableDisplayHandles() {
        assertEquals("NASA", FacebookUrlNormalizer.displayHandle("https://www.facebook.com/NASA"))
        assertEquals("id:4", FacebookUrlNormalizer.displayHandle("https://www.facebook.com/profile.php?id=4"))
    }
}
