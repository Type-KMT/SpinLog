package io.github.typekmt.spinlog.data.preferences

import android.content.Context
import android.content.SharedPreferences
import io.github.typekmt.spinlog.core.model.PrivacySettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Immutable snapshot of [PrivacySettings] paired with a monotonic [generation] token.
 * Any change to offline-only or oEmbed opt-in settings advances [generation], allowing
 * in-flight artwork requests to detect revocation (and prevent stale resurrection after re-enable).
 */
data class PrivacyPolicySnapshot(
    val settings: PrivacySettings,
    val generation: Long
)

/**
 * Local SharedPreferences store for SpinLog privacy & network settings.
 * Defaults are strictly local-first: offline-only mode ON, external oEmbed artwork OFF.
 */
class PrivacyPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val generationCounter = AtomicLong(1L)

    private val _policyState = MutableStateFlow(
        PrivacyPolicySnapshot(settings = readCurrent(), generation = generationCounter.get())
    )
    val policyState: StateFlow<PrivacyPolicySnapshot> = _policyState.asStateFlow()

    private val _settings = MutableStateFlow(_policyState.value.settings)
    val settings: StateFlow<PrivacySettings> = _settings.asStateFlow()

    fun currentPolicySnapshot(): PrivacyPolicySnapshot = _policyState.value

    fun setOfflineOnlyMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OFFLINE_ONLY, enabled).apply()
        publishUpdatedSettings()
    }

    fun setOEmbedArtworkOptIn(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OEMBED_OPT_IN, enabled).apply()
        publishUpdatedSettings()
    }

    fun resetToDefaults() {
        prefs.edit()
            .putBoolean(KEY_OFFLINE_ONLY, DEFAULT_OFFLINE_ONLY)
            .putBoolean(KEY_OEMBED_OPT_IN, DEFAULT_OEMBED_OPT_IN)
            .apply()
        publishUpdatedSettings()
    }

    private fun publishUpdatedSettings() {
        val next = readCurrent()
        val nextGen = generationCounter.incrementAndGet()
        _policyState.value = PrivacyPolicySnapshot(settings = next, generation = nextGen)
        _settings.value = next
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
