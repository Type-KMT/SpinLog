package io.github.typekmt.spinlog.ui.components

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpotifyIntentHelperTest {

    @Test
    fun spotifyIntents_targetSpotifyPackage_andFallbackToVerifiedHttpsUrl_andBlockWhenOfflineOnly() {
        val link = SpotifyLinks.parse("spotify:track:4uLU6hMCjMI75M1A2tKUQC")
        assertNotNull(link)

        val appIntent = buildSpotifyAppIntent(link!!)
        assertEquals(Intent.ACTION_VIEW, appIntent.action)
        assertEquals(SPOTIFY_ANDROID_PACKAGE, appIntent.`package`)
        assertEquals("spotify:track:4uLU6hMCjMI75M1A2tKUQC", appIntent.dataString)

        val webIntent = buildSpotifyWebFallbackIntent(link)
        assertEquals(Intent.ACTION_VIEW, webIntent.action)
        assertNull(webIntent.`package`)
        assertEquals("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC", webIntent.dataString)

        val app = ApplicationProvider.getApplicationContext<Application>()
        // Offline-only mode must strictly prevent external launch
        assertFalse(openInSpotify(app, link.spotifyUri, offlineOnlyMode = true))
        // Invalid URI must never launch
        assertFalse(openInSpotify(app, "https://evil.example.com/track/123", offlineOnlyMode = false))
    }
}
