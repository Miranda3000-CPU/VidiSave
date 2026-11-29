package com.example

import com.example.data.SocialPlatform
import com.example.download.MediaStorageHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

import java.util.Locale

class ExampleUnitTest {
    @Test
    fun detectPlatform_identifiesInstagramFacebookAndDirectLinks() {
        assertEquals(
            SocialPlatform.INSTAGRAM,
            SocialPlatform.detectFromUrl("https://www.instagram.com/reel/C12345/")
        )
        assertEquals(
            SocialPlatform.INSTAGRAM,
            SocialPlatform.detectFromUrl("https://instagr.am/p/XYZ/")
        )
        assertEquals(
            SocialPlatform.FACEBOOK,
            SocialPlatform.detectFromUrl("https://www.facebook.com/watch/?v=123456")
        )
        assertEquals(
            SocialPlatform.FACEBOOK,
            SocialPlatform.detectFromUrl("https://fb.watch/abc123/")
        )
        assertEquals(
            SocialPlatform.DIRECT,
            SocialPlatform.detectFromUrl("https://cdn.example.com/video.mp4")
        )
        assertNull(SocialPlatform.detectFromUrl("texto invalido"))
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
