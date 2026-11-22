package social.tbone.bridge

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialBridgePlatformsTest {

    @Test
    fun autoDetectsAndNormalizesAllFourPlatforms() {
        assertEquals(BridgePlatform.FACEBOOK, SocialBridgeUrlNormalizer.detectPlatform("https://www.facebook.com/NASA"))
        assertEquals(BridgePlatform.BLUESKY, SocialBridgeUrlNormalizer.detectPlatform("https://bsky.app/profile/alice.bsky.social"))
        assertEquals(BridgePlatform.BLUESKY, SocialBridgeUrlNormalizer.detectPlatform("alice.bsky.social"))
        assertEquals(BridgePlatform.MASTODON, SocialBridgeUrlNormalizer.detectPlatform("@Gargron@mastodon.social"))
        assertEquals(BridgePlatform.MASTODON, SocialBridgeUrlNormalizer.detectPlatform("https://fosstodon.org/@kde"))
        assertEquals(BridgePlatform.TELEGRAM, SocialBridgeUrlNormalizer.detectPlatform("https://t.me/s/durov"))
        assertEquals(BridgePlatform.TELEGRAM, SocialBridgeUrlNormalizer.detectPlatform("t.me/durov"))

        assertEquals("https://bsky.app/profile/alice.bsky.social", SocialBridgeUrlNormalizer.normalize(BridgePlatform.BLUESKY, "alice"))
        assertEquals("https://bsky.app/profile/bsky.app", SocialBridgeUrlNormalizer.normalize(BridgePlatform.BLUESKY, "@bsky.app"))
        assertEquals("https://mastodon.social/@Gargron", SocialBridgeUrlNormalizer.normalize(BridgePlatform.MASTODON, "@Gargron@mastodon.social"))
        assertEquals("https://threads.net/@zuck", SocialBridgeUrlNormalizer.normalize(BridgePlatform.MASTODON, "zuck@threads.net"))
        assertEquals("https://t.me/s/durov", SocialBridgeUrlNormalizer.normalize(BridgePlatform.TELEGRAM, "@durov"))
        assertNull(SocialBridgeUrlNormalizer.normalize(BridgePlatform.TELEGRAM, "https://t.me/+privateInvite"))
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
    fun parsesMastodonApiWithContentWarningImagesAndSelfReply() {
        val handle = SocialBridgeUrlNormalizer.parseMastodonHandle("@Gargron@mastodon.social")!!
        val accountJson = """
            {
              "id": "1",
              "username": "Gargron",
              "display_name": "Eugen Rochko",
              "note": "<p>Founder of <a href=\"https://joinmastodon.org\">joinmastodon.org</a></p>",
              "avatar_static": "https://files.mastodon.social/avatar.png",
              "header_static": "https://files.mastodon.social/header.png"
            }
        """.trimIndent()
        val statusesJson = """
            [
              {
                "id": "102",
                "created_at": "2026-11-21T14:02:00.000Z",
                "url": "https://mastodon.social/@Gargron/102",
                "in_reply_to_id": "101",
                "in_reply_to_account_id": "1",
                "spoiler_text": "",
                "content": "<p>Link to changelog: <a href=\"https://blog.joinmastodon.org/release\">blog.joinmastodon.org/re…</a></p>",
                "media_attachments": []
              },
              {
                "id": "101",
                "created_at": "2026-11-21T14:00:00.000Z",
                "url": "https://mastodon.social/@Gargron/101",
                "in_reply_to_id": null,
                "in_reply_to_account_id": null,
                "spoiler_text": "Release notes",
                "content": "<p>Hello Fediverse!<br />Second line.</p>",
                "media_attachments": [
                  { "type": "image", "url": "https://files.mastodon.social/pic1.jpg" }
                ]
              }
            ]
        """.trimIndent()

        val parsed = MastodonBridgeParser.parseApiResponses(accountJson, statusesJson, handle)
        assertEquals("Eugen Rochko", parsed.name)
        assertTrue(parsed.bio.contains("https://joinmastodon.org"))
        assertEquals(1, parsed.posts.size)

        val post = parsed.posts.first()
        assertEquals("Hello Fediverse!\nSecond line.", post.text)
        assertEquals("Release notes", post.contentWarning)
        assertEquals(listOf("https://files.mastodon.social/pic1.jpg"), post.imageUrls)
        assertNotNull(post.pinnedComment)
        assertEquals(listOf("https://blog.joinmastodon.org/release"), post.pinnedComment!!.extractedUrls)

        // Verify NIP-36 content-warning tag emitted by note builder.
        val note = FacebookBridgeNoteBuilder.buildNote(
            pubkey = "0".repeat(64),
            post = post,
            uploadedMedia = emptyList(),
            nowSec = 1_795_270_000L,
        )
        val cwTag = note.tags.firstOrNull { it[0].jsonPrimitive.content == "content-warning" }
        assertNotNull(cwTag)
        assertEquals("Release notes", cwTag!![1].jsonPrimitive.content)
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
