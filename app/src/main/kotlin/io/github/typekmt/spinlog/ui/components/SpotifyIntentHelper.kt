package io.github.typekmt.spinlog.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.typekmt.spinlog.core.model.SpotifyLinks

/**
 * Safely opens a validated Spotify catalog URI in the Spotify app,
 * falling back to the canonical HTTPS web URL if the Spotify app is not installed.
 */
fun openInSpotify(context: Context, rawUri: String?): Boolean {
    val link = SpotifyLinks.parse(rawUri) ?: return false
    val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(link.spotifyUri)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(appIntent)
        true
    } catch (_: ActivityNotFoundException) {
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(link.webUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(webIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
