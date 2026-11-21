package social.tbone.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FacebookHtmlParserTest {

    @Test
    fun parsesPagePluginHtmlWithProfileAlbumsAndSharedStory() {
        val sampleHtml = """
            <html><body><script>
            ["root",[{"constructor":{"__m":"PagePluginV2.react"},"props":{
                "pageID":"100044561550831",
                "pageName":"NASA",
                "pageDescription":"Explore the universe and discover our home planet.",
                "profilePicURL":"https://scontent.example.net/avatar.png",
                "coverPhotoURL":"https://scontent.example.net/cover.jpg",
                "timelinePosts":[
                    {
                        "message":"Album post #space",
                        "createdTime":1795198000,
                        "photoURL":"https://scontent.example.net/first.jpg",
                        "albumPhotoURLs":[
                            "https://scontent.example.net/p1.jpg",
                            "https://scontent.example.net/p2.jpg"
                        ],
                        "attachedStory":null
                    },
                    {
                        "message":"",
                        "createdTime":1795197000,
                        "photoURL":null,
                        "albumPhotoURLs":[],
                        "attachedStory":{
                            "actorName":"NASA Solar System",
                            "message":"Join the Dragonfly mission!",
                            "photoURL":"https://scontent.example.net/shared.jpg"
                        }
                    }
                ]
            }}]]
            </script></body></html>
        """.trimIndent()

        val parsed = FacebookHtmlParser.parsePagePluginHtml(sampleHtml, "https://www.facebook.com/NASA")
        assertNotNull(parsed)
        parsed!!
        assertEquals("100044561550831", parsed.pageId)
        assertEquals("NASA", parsed.name)
        assertEquals("Explore the universe and discover our home planet.", parsed.bio)
        assertEquals("https://scontent.example.net/avatar.png", parsed.avatarUrl)
        assertEquals("https://scontent.example.net/cover.jpg", parsed.bannerUrl)
        assertEquals(2, parsed.posts.size)

        val albumPost = parsed.posts[0]
        assertEquals("Album post #space", albumPost.text)
        assertEquals(listOf("https://scontent.example.net/p1.jpg", "https://scontent.example.net/p2.jpg"), albumPost.imageUrls)

        val sharedPost = parsed.posts[1]
        assertEquals("NASA Solar System", sharedPost.sharedAuthor)
        assertEquals("Join the Dragonfly mission!", sharedPost.sharedText)
        assertEquals(listOf("https://scontent.example.net/shared.jpg"), sharedPost.imageUrls)
    }

    @Test
    fun parsesDesktopProfileFallbackHtmlAndDeduplicatesImages() {
        val sampleHtml = """
            <html>
            <head>
                <title>Mark Zuckerberg</title>
                <meta property="og:title" content="Mark Zuckerberg" />
                <meta property="og:description" content="Mark Zuckerberg. 121,433,940 followers &#xb7; 642,564 talking about this. Bringing the world closer together." />
                <meta property="og:image" content="https://scontent.example.net/og_avatar.jpg?stp=s720x720" />
            </head>
            <body>
                <script type="application/json">{
                    "profile_header_renderer": {
                        "user": {
                            "id": "4",
                            "name": "Mark Zuckerberg",
                            "cover_photo": { "photo": { "image": { "uri": "https://scontent.example.net/banner.jpg" } } }
                        }
                    },
                    "delegate_page": {
                        "best_description": { "text": "Bringing the world closer together." }
                    },
                    "timeline_list_feed_units": {
                        "edges": [{
                            "node": {
                                "post_id": "10118155444854771",
                                "creation_time": 1793554070,
                                "wwwURL": "https://www.facebook.com/zuck/posts/pfbid123",
                                "comet_sections": {
                                    "content": {
                                        "story": {
                                            "message": { "text": "Burger night with the family" },
                                            "attachments": [{
                                                "styles": {
                                                    "attachment": {
                                                        "all_subattachments": {
                                                            "nodes": [{
                                                                "media": {
                                                                    "image": { "uri": "https://scontent.example.net/small.jpg" },
                                                                    "viewer_image": { "uri": "https://scontent.example.net/large.jpg" }
                                                                }
                                                            }]
                                                        }
                                                    }
                                                }
                                            }]
                                        }
                                    }
                                }
                            }
                        }]
                    }
                }</script>
            </body>
            </html>
        """.trimIndent()

        val parsed = FacebookHtmlParser.parseDesktopProfileHtml(sampleHtml, "https://www.facebook.com/zuck")
        assertNotNull(parsed)
        parsed!!
        assertEquals("4", parsed.pageId)
        assertEquals("Mark Zuckerberg", parsed.name)
        assertEquals("Bringing the world closer together.", parsed.bio)
        assertEquals("https://scontent.example.net/og_avatar.jpg?stp=s720x720", parsed.avatarUrl)
        assertEquals("https://scontent.example.net/banner.jpg", parsed.bannerUrl)
        assertEquals(1, parsed.posts.size)
        val post = parsed.posts.first()
        assertEquals("10118155444854771", post.postId)
        assertEquals("Burger night with the family", post.text)
        assertEquals("https://www.facebook.com/zuck/posts/pfbid123", post.permalinkUrl)
        assertEquals(listOf("https://scontent.example.net/large.jpg"), post.imageUrls)
    }

    @Test
    fun rejectsLoginWallHtml() {
        val loginWall = """
            <html><head><title>Facebook - log in or sign up</title></head><body></body></html>
        """.trimIndent()
        assertNull(FacebookHtmlParser.parseDesktopProfileHtml(loginWall, "https://www.facebook.com/private"))
    }

    @Test
    fun fingerprintIsDeterministicIgnoringCdnTokens() {
        val fp1 = FacebookHtmlParser.computePostFingerprint("100044561550831", null, 1795198000L, "Hello   world!", 2)
        val fp2 = FacebookHtmlParser.computePostFingerprint("100044561550831", null, 1795198000L, "hello world!", 2)
        assertEquals(fp1, fp2)
        assertTrue(fp1.length == 32)
    }
}
