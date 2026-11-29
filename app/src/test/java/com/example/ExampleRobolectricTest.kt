package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SocialPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name and creator info from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("VidiSave", context.getString(R.string.app_name))
        assertEquals("Criado por Jeiel Miranda", context.getString(R.string.about_created_by_name))
    }

    @Test
    fun `detect social platforms from urls`() {
        assertEquals(
            SocialPlatform.INSTAGRAM,
            SocialPlatform.detectFromUrl("https://www.instagram.com/reel/ABC123/")
        )
        assertEquals(
            SocialPlatform.FACEBOOK,
            SocialPlatform.detectFromUrl("https://fb.watch/xyz123/")
        )
        assertNull(SocialPlatform.detectFromUrl("not-a-valid-url"))
    }
}
