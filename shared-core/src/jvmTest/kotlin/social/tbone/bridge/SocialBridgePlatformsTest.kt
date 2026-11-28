package social.tbone.bridge

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialBridgePlatformsTest {

    @Test
    fun autoDetectsAndNormalizesEverySupportedPlatform() {
        assertEquals(BridgePlatform.FACEBOOK, SocialBridgeUrlNormalizer.detectPlatform("https://www.facebook.com/NASA"))
        assertEquals(BridgePlatform.BLUESKY, SocialBridgeUrlNormalizer.detectPlatform("https://bsky.app/profile/alice.bsky.social"))
        assertEquals(BridgePlatform.BLUESKY, SocialBridgeUrlNormalizer.detectPlatform("alice.bsky.social"))
        assertEquals(BridgePlatform.SUBSTACK, SocialBridgeUrlNormalizer.detectPlatform("https://newsletter.substack.com/p/essay"))
        assertEquals(BridgePlatform.SUBSTACK, SocialBridgeUrlNormalizer.detectPlatform("newsletter.substack.com"))
        assertEquals(BridgePlatform.MYSPACE, SocialBridgeUrlNormalizer.detectPlatform("https://myspace.com/tom"))
        assertEquals(BridgePlatform.TELEGRAM, SocialBridgeUrlNormalizer.detectPlatform("https://t.me/s/durov"))
        assertEquals(BridgePlatform.TELEGRAM, SocialBridgeUrlNormalizer.detectPlatform("t.me/durov"))

        assertEquals("https://bsky.app/profile/alice.bsky.social", SocialBridgeUrlNormalizer.normalize(BridgePlatform.BLUESKY, "alice"))
        assertEquals("https://t.me/s/durov", SocialBridgeUrlNormalizer.normalize(BridgePlatform.TELEGRAM, "@durov"))
        assertNull(SocialBridgeUrlNormalizer.normalize(BridgePlatform.TELEGRAM, "https://t.me/+privateInvite"))
    }

    @Test
    fun fediverseInputIsNoLongerDetectedOrNormalized() {
        // Mastodon was removed as a bridge option in 0.8.4: a Fediverse handle must
        // fall through detection instead of silently creating a dead bridge, and the
        // retired id must stay recognisable so old rows are labelled honestly.
        assertNull(SocialBridgeUrlNormalizer.detectPlatform("@Gargron@mastodon.social"))
        assertNull(SocialBridgeUrlNormalizer.detectPlatform("https://fosstodon.org/@kde"))
        assertTrue(BridgePlatform.isRetired("MASTODON"))
        assertTrue(BridgePlatform.isRetired("mastodon"))
        assertNull(BridgePlatform.fromIdOrNull("MASTODON"))
        assertEquals("Mastodon (retired)", BridgePlatform.displayNameForId("MASTODON"))
        assertEquals(BridgePlatform.FACEBOOK, BridgePlatform.fromId("something-else"))
        assertFalse(BridgePlatform.entries.any { it.id == "MASTODON" })
    }

    @Test
    fun normalizesSubstackPublicationsAndMySpaceProfiles() {
        assertEquals(
            "https://newsletter.substack.com",
            SocialBridgeUrlNormalizer.normalize(BridgePlatform.SUBSTACK, "newsletter"),
        )
        assertEquals(
            "https://newsletter.substack.com",
            SocialBridgeUrlNormalizer.normalize(BridgePlatform.SUBSTACK, "@newsletter.substack.com"),
        )
        // A post URL bridges the publication's timeline, not the single post.
        assertEquals(
            "https://newsletter.substack.com",
            SocialBridgeUrlNormalizer.normalize(BridgePlatform.SUBSTACK, "https://newsletter.substack.com/p/essay"),
        )
        assertEquals(
            "https://substack.com/@someone",
            SocialBridgeUrlNormalizer.normalize(BridgePlatform.SUBSTACK, "https://substack.com/@someone"),
        )
        // Custom domains are trusted when pasted with a scheme.
        assertEquals(
            "https://blog.example.com",
            SocialBridgeUrlNormalizer.normalize(BridgePlatform.SUBSTACK, "https://blog.example.com/p/essay"),
        )
        assertNull(SocialBridgeUrlNormalizer.normalize(BridgePlatform.SUBSTACK, "not a domain"))

        assertEquals("https://myspace.com/tom", SocialBridgeUrlNormalizer.normalize(BridgePlatform.MYSPACE, "tom"))
        assertEquals("https://myspace.com/tom", SocialBridgeUrlNormalizer.normalize(BridgePlatform.MYSPACE, "@Tom"))
        assertEquals(
            "https://myspace.com/tom",
            SocialBridgeUrlNormalizer.normalize(BridgePlatform.MYSPACE, "https://www.myspace.com/tom/stream"),
        )
        assertNull(SocialBridgeUrlNormalizer.normalize(BridgePlatform.MYSPACE, "https://example.com/tom"))
        assertEquals(
            "newsletter",
            SocialBridgeUrlNormalizer.displayHandle(BridgePlatform.SUBSTACK, "https://newsletter.substack.com"),
        )
        assertEquals("tom", SocialBridgeUrlNormalizer.displayHandle(BridgePlatform.MYSPACE, "https://myspace.com/tom"))
    }

    @Test
    fun parsesSubstackRssIntoLongFormArticles() {
        val rss = """
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <title>Ada's Newsletter</title>
                <description>Essays about protocols.</description>
                <image><url>https://substackcdn.com/image/avatar.png</url></image>
                <item>
                  <title>Why notes are not articles</title>
                  <link>https://newsletter.substack.com/p/why-notes-are-not-articles</link>
                  <guid>https://newsletter.substack.com/p/why-notes-are-not-articles</guid>
                  <pubDate>Fri, 20 Nov 2026 10:00:00 GMT</pubDate>
                  <description>&lt;p&gt;A short standfirst.&lt;/p&gt;</description>
                  <content:encoded><![CDATA[
                    <p>The first paragraph, with <strong>emphasis</strong> and a
                       <a href="https://example.com/full">truncated…</a> link.</p>
                    <h2>A heading</h2>
                    <p>Second paragraph.</p>
                    <div class="subscription-widget-wrap"><p>Subscribe now</p></div>
                    <script>tracker()</script>
                    <p><img src="https://substackcdn.com/image/cover.png" /></p>
                    <ul><li>one</li><li>two</li></ul>
                  ]]></content:encoded>
                  <enclosure url="https://substackcdn.com/image/cover.png" type="image/png" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val profile = SubstackBridgeParser.parseFeed(rss, "https://newsletter.substack.com")
        assertNotNull(profile)
        assertEquals("Ada's Newsletter", profile!!.name)
        assertEquals("https://newsletter.substack.com", profile.canonicalUrl)
        assertEquals(1, profile.posts.size)

        val post = profile.posts.first()
        assertEquals("Why notes are not articles", post.longFormTitle)
        assertEquals("A short standfirst.", post.longFormSummary)
        val body = post.longFormBody.orEmpty()
        assertTrue(body.contains("The first paragraph, with **emphasis**"))
        // Truncated link text is replaced by the real URL rather than lost.
        assertTrue(body.contains("(https://example.com/full)"))
        assertTrue(body.contains("## A heading"))
        assertTrue(body.contains("- one"))
        // Paywall/subscribe machinery and scripts never reach the article.
        assertFalse(body.contains("Subscribe now"))
        assertFalse(body.contains("tracker"))
        assertEquals("why-notes-are-not-articles", post.postId)
        assertTrue(post.imageUrls.contains("https://substackcdn.com/image/cover.png"))
        assertTrue(post.isLongForm)
        assertEquals(1795168800L, post.createdAtSec)
    }

    @Test
    fun parsesSubstackArchiveApiAsFeedFallback() {
        val archiveJson = """
            [
              {
                "title": "Second essay",
                "subtitle": "On replaceable events",
                "canonical_url": "https://newsletter.substack.com/p/second-essay",
                "slug": "second-essay",
                "post_date": "2026-11-19T08:30:00.000Z",
                "description": "<p>Body one.</p><p>Body two.</p>",
                "cover_image": "https://substackcdn.com/image/cover2.png"
              }
            ]
        """.trimIndent()

        val profile = SubstackBridgeParser.parseArchive(archiveJson, "https://newsletter.substack.com")
        assertNotNull(profile)
        val post = profile!!.posts.single()
        assertEquals("Second essay", post.longFormTitle)
        assertEquals("On replaceable events", post.longFormSummary)
        assertEquals("Body one.\n\nBody two.", post.longFormBody)
        assertEquals(1795077000L, post.createdAtSec)
        assertEquals("second-essay", post.postId)
        assertNull(SubstackBridgeParser.parseArchive("null", "https://x.substack.com"))
    }

    @Test
    fun parsesMySpaceHydrationPayloadAndFallsBackToOpenGraph() {
        val html = """
            <html><head>
              <meta property="og:title" content="Tom Anderson" />
              <meta property="og:description" content="MySpace Tom." />
              <meta property="og:image" content="https://myspacecdn.example/tom.jpg" />
            </head><body>
            <script>window.__INITIAL_STATE__ = {"stream":{"items":[
              {"id":"p1","content":"<p>Hello&nbsp;everyone</p>","postedOn":1795080000000},
              {"id":"p2","content":"Second post","createdAt":"2026-11-18T09:00:00Z"},
              {"id":"chrome","content":"Home","postedOn":0}
            ]}};</script>
            </body></html>
        """.trimIndent()

        val profile = MySpaceBridgeParser.parseProfile(html, "https://myspace.com/tom")
        assertNotNull(profile)
        assertEquals("Tom Anderson", profile!!.name)
        assertEquals("MySpace Tom.", profile.bio)
        assertEquals("https://myspacecdn.example/tom.jpg", profile.avatarUrl)
        assertEquals(2, profile.posts.size)
        assertTrue(MySpaceBridgeParser.hasReadableTimeline(profile))
        val newest = profile.posts.first()
        assertEquals("Hello everyone", newest.text)
        assertEquals(1795080000L, newest.createdAtSec)

        // A login wall / empty page yields identity only, which the fetcher rejects.
        val walled = MySpaceBridgeParser.parseProfile(
            """<html><head><meta property="og:title" content="Private" /></head></html>""",
            "https://myspace.com/private",
        )
        assertNotNull(walled)
        assertFalse(MySpaceBridgeParser.hasReadableTimeline(walled!!))
        assertNull(MySpaceBridgeParser.parseProfile("", "https://myspace.com/tom"))
    }

    @Test
    fun parsesBlueskyProfileFeedImagesLinksAndSelfReplies() {
        val profileJson = """
            {
              "did": "did:plc:alice123",
              "handle": "alice.bsky.social",
              "displayName": "Alice",
              "description": "Building open protocols.",
              "avatar": "https://cdn.bsky.app/avatar.jpg",
              "banner": "https://cdn.bsky.app/banner.jpg"
            }
        """.trimIndent()

        val feedJson = """
            {
              "feed": [
                {
                  "post": {
                    "uri": "at://did:plc:alice123/app.bsky.feed.post/reply01",
                    "author": { "did": "did:plc:alice123", "handle": "alice.bsky.social" },
                    "record": {
                      "text": "Full guide here: example.com/very-long-ar...",
                      "createdAt": "2026-11-21T12:05:00.000Z",
                      "facets": [{
                        "features": [{
                          "${'$'}type": "app.bsky.richtext.facet#link",
                          "uri": "https://example.com/very-long-article-slug"
                        }]
                      }]
                    }
                  },
                  "reply": {
                    "root": {
                      "uri": "at://did:plc:alice123/app.bsky.feed.post/root01",
                      "author": { "did": "did:plc:alice123" }
                    },
                    "parent": {
                      "uri": "at://did:plc:alice123/app.bsky.feed.post/root01",
                      "author": { "did": "did:plc:alice123" }
                    }
                  }
                },
                {
                  "post": {
                    "uri": "at://did:plc:alice123/app.bsky.feed.post/root01",
                    "author": { "did": "did:plc:alice123", "handle": "alice.bsky.social" },
                    "record": {
                      "text": "Just shipped our new release! #nostr",
                      "createdAt": "2026-11-21T12:00:00.000Z"
                    },
                    "embed": {
                      "${'$'}type": "app.bsky.embed.images#view",
                      "images": [
                        { "fullsize": "https://cdn.bsky.app/p1.jpg", "thumb": "https://cdn.bsky.app/p1_thumb.jpg" }
                      ]
                    }
                  }
                },
                {
                  "post": {
                    "uri": "at://did:plc:other999/app.bsky.feed.post/repost01",
                    "author": { "did": "did:plc:other999", "handle": "bob.bsky.social" },
                    "record": { "text": "Someone else", "createdAt": "2026-11-21T11:00:00.000Z" }
                  },
                  "reason": { "${'$'}type": "app.bsky.feed.defs#reasonRepost" }
                }
              ]
            }
        """.trimIndent()

        val parsed = BlueskyBridgeParser.parse(profileJson, feedJson, "https://bsky.app/profile/alice.bsky.social")
        assertEquals("Alice", parsed.name)
        assertEquals("Building open protocols.", parsed.bio)
        assertEquals("https://cdn.bsky.app/avatar.jpg", parsed.avatarUrl)
        assertEquals("https://cdn.bsky.app/banner.jpg", parsed.bannerUrl)
        assertEquals(1, parsed.posts.size)

        val post = parsed.posts.first()
        assertEquals("Just shipped our new release! #nostr", post.text)
        assertEquals(listOf("https://cdn.bsky.app/p1.jpg"), post.imageUrls)
        assertEquals("https://bsky.app/profile/alice.bsky.social/post/root01", post.permalinkUrl)
        assertNotNull(post.pinnedComment)
        assertEquals(listOf("https://example.com/very-long-article-slug"), post.pinnedComment!!.extractedUrls)
        assertTrue(post.pinnedComment!!.text.contains("https://example.com/very-long-article-slug"))
    }

    @Test
    fun parsesTelegramPublicChannelHtmlWithPhotosAndLinks() {
        val html = """
            <html><body>
              <div class="tgme_channel_info">
                <i class="tgme_page_photo_image"><img src="https://cdn4.telesco.pe/file/avatar.jpg"></i>
                <div class="tgme_channel_info_header_title"><span dir="auto">Pavel Durov</span></div>
                <div class="tgme_channel_info_description">Founder of Telegram.</div>
              </div>
              <div class="tgme_widget_message_wrap js-widget_message_wrap">
                <div class="tgme_widget_message" data-post="durov/568">
                  <div class="tgme_widget_message_bubble">
                    <a class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn4.telesco.pe/file/photo1.jpg')"></a>
                    <div class="tgme_widget_message_text js-message_text" dir="auto">Privacy matters.<br/>Read <a href="https://telegram.org/blog">the post</a>.</div>
                    <time datetime="2026-11-21T15:30:00+00:00">15:30</time>
                  </div>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val parsed = TelegramBridgeParser.parseChannelHtml(html, "durov")
        assertNotNull(parsed)
        parsed!!
        assertEquals("Pavel Durov", parsed.name)
        assertEquals("Founder of Telegram.", parsed.bio)
        assertEquals("https://cdn4.telesco.pe/file/avatar.jpg", parsed.avatarUrl)
        assertEquals(1, parsed.posts.size)

        val post = parsed.posts.first()
        assertEquals("568", post.postId)
        assertEquals("https://t.me/durov/568", post.permalinkUrl)
        assertTrue(post.text.contains("Privacy matters."))
        assertTrue(post.text.contains("https://telegram.org/blog"))
        assertEquals(listOf("https://cdn4.telesco.pe/file/photo1.jpg"), post.imageUrls)
    }
}
