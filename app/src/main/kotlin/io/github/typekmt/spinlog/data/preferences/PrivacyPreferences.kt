package io.github.typekmt.spinlog.data.preferences

import android.content.Context
import android.content.SharedPreferences
import io.github.typekmt.spinlog.core.model.PrivacySettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local SharedPreferences store for SpinLog privacy & network settings.
 * Defaults are strictly local-first: offline-only mode ON, external oEmbed artwork OFF.
 */
class PrivacyPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readCurrent())
    val settings: StateFlow<PrivacySettings> = _settings.asStateFlow()

    fun setOfflineOnlyMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OFFLINE_ONLY, enabled).apply()
        _settings.value = readCurrent()
    }

    fun setOEmbedArtworkOptIn(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OEMBED_OPT_IN, enabled).apply()
        _settings.value = readCurrent()
    }

    fun resetToDefaults() {
        prefs.edit()
            .putBoolean(KEY_OFFLINE_ONLY, DEFAULT_OFFLINE_ONLY)
            .putBoolean(KEY_OEMBED_OPT_IN, DEFAULT_OEMBED_OPT_IN)
            .apply()
        _settings.value = readCurrent()
    }

    private fun readCurrent(): PrivacySettings {
        return PrivacySettings(
            offlineOnlyMode = prefs.getBoolean(KEY_OFFLINE_ONLY, DEFAULT_OFFLINE_ONLY),
            oEmbedArtworkOptIn = prefs.getBoolean(KEY_OEMBED_OPT_IN, DEFAULT_OEMBED_OPT_IN)
        )
    }

    companion object {
        private const val PREFS_NAME = "spinlog_privacy_prefs"
        private const val KEY_OFFLINE_ONLY = "offline_only_mode"
        private const val KEY_OEMBED_OPT_IN = "oembed_artwork_opt_in"
        private const val DEFAULT_OFFLINE_ONLY = true
        private const val DEFAULT_OEMBED_OPT_IN = false
    }
}
