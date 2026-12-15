package io.github.typekmt.spinlog.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.typekmt.spinlog.core.model.SpotifyDeepLink
import io.github.typekmt.spinlog.core.model.SpotifyLinks

const val SPOTIFY_ANDROID_PACKAGE = "com.spotify.music"

fun buildSpotifyAppIntent(link: SpotifyDeepLink): Intent {
    return Intent(Intent.ACTION_VIEW, Uri.parse(link.spotifyUri)).apply {
        setPackage(SPOTIFY_ANDROID_PACKAGE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

fun buildSpotifyWebFallbackIntent(link: SpotifyDeepLink): Intent {
    return Intent(Intent.ACTION_VIEW, Uri.parse(link.webUrl)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/**
 * Opens a validated Spotify catalog URI strictly on explicit user action.
 * Respects [offlineOnlyMode]: when true, external app/web navigation is blocked.
 * Prefers the official Spotify Android app (`com.spotify.music`) and falls back to the
 * verified HTTPS `open.spotify.com` URL if the Spotify app is not installed.
 */
fun openInSpotify(
    context: Context,
    rawUri: String?,
    offlineOnlyMode: Boolean
): Boolean {
    if (offlineOnlyMode) return false
    val link = SpotifyLinks.parse(rawUri) ?: return false
    return try {
        context.startActivity(buildSpotifyAppIntent(link))
        true
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(buildSpotifyWebFallbackIntent(link))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
