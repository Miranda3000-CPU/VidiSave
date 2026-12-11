package com.example

import com.example.data.SocialPlatform
import com.example.download.MediaStorageHelper
import com.example.download.SocialVideoExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class ExampleUnitTest {
    @Test
    fun normalizeAndDetectPlatform_handlesRealFacebookShareStoryAndMobileUrls() {
        val reelMobile = "https://m.facebook.com/reel/1909500313550440/#"
        assertEquals(
            "https://m.facebook.com/reel/1909500313550440/",
            SocialPlatform.normalizeUrl(reelMobile)
        )
        assertEquals(SocialPlatform.FACEBOOK, SocialPlatform.detectFromUrl(reelMobile))

        val storyUrl = "https://www.facebook.com/story.php?story_fbid=1678207297008907&id=100044589576894#"
        assertEquals(
            "https://www.facebook.com/story.php?story_fbid=1678207297008907&id=100044589576894",
            SocialPlatform.normalizeUrl(storyUrl)
        )
        assertEquals(SocialPlatform.FACEBOOK, SocialPlatform.detectFromUrl(storyUrl))

        val shareBackslashUrl = """[14:32, 29/11/2026] Jeiel: https:\\www.facebook.com/share/r/1Goa91s5Ny/"""
        assertEquals(
            "https://www.facebook.com/share/r/1Goa91s5Ny/",
            SocialPlatform.normalizeUrl(shareBackslashUrl)
        )
        assertEquals(SocialPlatform.FACEBOOK, SocialPlatform.detectFromUrl(shareBackslashUrl))

        assertEquals(
            SocialPlatform.INSTAGRAM,
            SocialPlatform.detectFromUrl("https://www.instagram.com/reel/C12345/")
        )
        assertNull(SocialPlatform.detectFromUrl("texto invalido"))
    }


    @Test
    fun normalizeAndDetectPlatform_handlesInstagramReelShareVariants() {
        val copiedLink = "https://www.instagram.com/reel/Dg0wv81Shq0/?l=1"
        val directMessageLink = "https://www.instagram.com/reel/Dg0wv81Shq0/?dmpr=MXN1YWlnZjJpbnAwYQ=="

        assertEquals(copiedLink, SocialPlatform.normalizeUrl(copiedLink))
        assertEquals(directMessageLink, SocialPlatform.normalizeUrl(directMessageLink))
        assertEquals(SocialPlatform.INSTAGRAM, SocialPlatform.detectFromUrl(copiedLink))
        assertEquals(SocialPlatform.INSTAGRAM, SocialPlatform.detectFromUrl(directMessageLink))
    }


    @Test
    fun instagramShortcodeToMediaId_decodesTheProvidedReel() {
        assertEquals(
            "4050076366279416500",
            SocialVideoExtractor.instagramShortcodeToMediaId("Dg0wv81Shq0")
        )
    }

    @Test
    fun parseInstagramPayload_extractsModernPolarisDataSjs() {
        val html = """
            <script type="application/json" data-sjs>
            {
              "require": [
                {
                  "xig_polaris_media": {
                    "if_not_gated_logged_out": {
                      "pk": "4050076366279416500",
                      "user": {"username": "criador"},
                      "caption": {"text": "Reel de teste"},
                      "video_versions": [
                        {
                          "width": 720,
                          "height": 1280,
                          "url": "https:\\/\\/scontent.cdninstagram.com\\/v\\/t50\\/clip-hd.mp4?token=hd\\u0026expires=999"
                        },
                        {
                          "width": 360,
                          "height": 640,
                          "url": "https:\\/\\/scontent.cdninstagram.com\\/v\\/t50\\/clip-sd.mp4?token=sd\\u0026expires=999"
                        }
                      ]
                    }
                  }
                }
              ]
            }
            </script>
        """.trimIndent()

        val parsed = SocialVideoExtractor.parseInstagramPayloadStatic(html, "Dg0wv81Shq0")
        assertEquals(
            "https://scontent.cdninstagram.com/v/t50/clip-hd.mp4?token=hd&expires=999",
            parsed.hdUrl
        )
        assertEquals(
            "https://scontent.cdninstagram.com/v/t50/clip-sd.mp4?token=sd&expires=999",
            parsed.sdUrl
        )
        assertEquals("@criador", parsed.author)
    }

    @Test
    fun parseInstagramPayload_extractsEscapedCdnMp4Url() {
        val html = """
            <script type="application/json">
            {"video_versions":[{"width":720,"url":"https:\/\/scontent.cdninstagram.com\/v\/t50\/clip.mp4?token=abc\u0026expires=999"}],"username":"criador"}
            </script>
        """.trimIndent()

        val parsed = SocialVideoExtractor.parseInstagramPayloadStatic(html)
        assertEquals("https://scontent.cdninstagram.com/v/t50/clip.mp4?token=abc&expires=999", parsed.hdUrl)
        assertEquals("@criador", parsed.author)
    }

    @Test
    fun parseFacebookPayload_extractsProgressiveAndRelayHdUrls() {
        val relaySample = """
            <script type="application/json">
            {
              "progressive_urls": [
                {"progressive_url": "https:\/\/video.fbcdn.net\/sd_video.mp4?efg=1", "metadata": {"quality": "SD"}},
                {"progressive_url": "https:\/\/video.fbcdn.net\/hd_video.mp4?efg=2", "metadata": {"quality": "HD"}}
              ],
              "ownerName": "Jeiel Miranda"
            }
            </script>
        """.trimIndent()
        val parsed = SocialVideoExtractor.parseFacebookPayloadStatic(relaySample)
        assertEquals("https://video.fbcdn.net/hd_video.mp4?efg=2", parsed.hdUrl)
        assertEquals("https://video.fbcdn.net/sd_video.mp4?efg=1", parsed.sdUrl)
        assertEquals("Jeiel Miranda", parsed.author)
    }

    @Test
    fun formatters_returnExpectedReadableStrings() {
        Locale.setDefault(Locale.US)
        assertEquals("0 MB", MediaStorageHelper.formatFileSize(0L))
        assertEquals("512 KB", MediaStorageHelper.formatFileSize(512L * 1024L))
        assertEquals("10.0 MB", MediaStorageHelper.formatFileSize(10L * 1024L * 1024L))
        assertEquals("01:05", MediaStorageHelper.formatDuration(65_000L))
        assertEquals(
            "IG_Meu_Video_7.mp4",
            MediaStorageHelper.buildDownloadFileName(7L, SocialPlatform.INSTAGRAM, "Meu Vídeo!")
        )
    }
}
