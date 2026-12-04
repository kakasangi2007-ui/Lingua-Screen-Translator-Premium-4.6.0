package com.screentranslator.app

import android.content.SharedPreferences
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.linguaSettingsDataStore by preferencesDataStore(name = "lingua_settings")

data class SettingsSnapshot(
    val sourceLanguage: String = "en",
    val targetLanguage: String = "fa",
    val themeMode: String = "system",
    val saveHistory: Boolean = true,
    val overlayEnabled: Boolean = false,
    val translationMode: String = "smart",
    val intervalMs: Long = 1500L,
    val engineMode: String = "auto",
    val onlineEndpoint: String = "",
    val allowOnline: Boolean = false,
    val autoDetectSource: Boolean = false,
    val onlineProvider: String = "libretranslate",
    val overlayTextScale: Float = 1f,
    val overlayOpacity: Float = 0.92f,
    val bubbleSizeDp: Float = 58f,
    val autoAppProfiles: Boolean = false
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val source = stringPreferencesKey("source_language")
        val target = stringPreferencesKey("target_language")
        val theme = stringPreferencesKey("theme_mode")
        val saveHistory = booleanPreferencesKey("save_history")
        val overlay = booleanPreferencesKey("overlay")
        val translationMode = stringPreferencesKey("translation_mode")
        val interval = longPreferencesKey("interval_ms")
        val engine = stringPreferencesKey("engine_mode")
        val endpoint = stringPreferencesKey("online_endpoint")
        val allowOnline = booleanPreferencesKey("allow_online_translation")
        val autoDetect = booleanPreferencesKey("auto_detect_source")
        val provider = stringPreferencesKey("online_provider")
        val textScale = floatPreferencesKey("overlay_text_scale")
        val opacity = floatPreferencesKey("overlay_opacity")
        val bubbleSize = floatPreferencesKey("bubble_size_dp")
        val autoProfiles = booleanPreferencesKey("auto_app_profiles")
        val migrated = booleanPreferencesKey("legacy_shared_preferences_migrated")
    }

    val settings: Flow<SettingsSnapshot> = context.linguaSettingsDataStore.data.map { p ->
        SettingsSnapshot(
            sourceLanguage = p[Keys.source] ?: "en",
            targetLanguage = p[Keys.target] ?: "fa",
            themeMode = p[Keys.theme] ?: "system",
            saveHistory = p[Keys.saveHistory] ?: true,
            overlayEnabled = p[Keys.overlay] ?: false,
            translationMode = p[Keys.translationMode] ?: "smart",
            intervalMs = p[Keys.interval] ?: 1500L,
            engineMode = p[Keys.engine] ?: "auto",
            onlineEndpoint = p[Keys.endpoint] ?: "",
            allowOnline = p[Keys.allowOnline] ?: false,
            autoDetectSource = p[Keys.autoDetect] ?: false,
            onlineProvider = p[Keys.provider] ?: "libretranslate",
            overlayTextScale = p[Keys.textScale] ?: 1f,
            overlayOpacity = p[Keys.opacity] ?: 0.92f,
            bubbleSizeDp = p[Keys.bubbleSize] ?: 58f,
            autoAppProfiles = p[Keys.autoProfiles] ?: false
        )
    }

    suspend fun migrateLegacy(preferences: SharedPreferences) {
        context.linguaSettingsDataStore.edit { p ->
            if (p[Keys.migrated] == true) return@edit
            p[Keys.source] = preferences.getString("source_language", "en") ?: "en"
            p[Keys.target] = preferences.getString("target_language", "fa") ?: "fa"
            p[Keys.theme] = preferences.getString("theme_mode", "system") ?: "system"
            p[Keys.saveHistory] = preferences.getBoolean("save_history", true)
            p[Keys.overlay] = preferences.getBoolean("overlay", false)
            p[Keys.translationMode] = preferences.getString("translation_mode", "smart") ?: "smart"
            p[Keys.interval] = preferences.getLong("interval_ms", 1500L)
            p[Keys.engine] = preferences.getString("engine_mode", "auto") ?: "auto"
            p[Keys.endpoint] = preferences.getString("online_endpoint", "") ?: ""
            p[Keys.allowOnline] = preferences.getBoolean("allow_online_translation", false)
            p[Keys.autoDetect] = preferences.getBoolean("auto_detect_source", false)
            p[Keys.provider] = preferences.getString("online_provider", "libretranslate") ?: "libretranslate"
            p[Keys.textScale] = preferences.getFloat("overlay_text_scale", 1f)
            p[Keys.opacity] = preferences.getFloat("overlay_opacity", 0.92f)
            p[Keys.bubbleSize] = preferences.getFloat("bubble_size_dp", 58f)
            p[Keys.autoProfiles] = preferences.getBoolean("auto_app_profiles", false)
            p[Keys.migrated] = true
        }
    }

    suspend fun save(snapshot: SettingsSnapshot) {
        context.linguaSettingsDataStore.edit { p ->
            p[Keys.source] = snapshot.sourceLanguage
            p[Keys.target] = snapshot.targetLanguage
            p[Keys.theme] = snapshot.themeMode
            p[Keys.saveHistory] = snapshot.saveHistory
            p[Keys.overlay] = snapshot.overlayEnabled
            p[Keys.translationMode] = snapshot.translationMode
            p[Keys.interval] = snapshot.intervalMs
            p[Keys.engine] = snapshot.engineMode
            p[Keys.endpoint] = snapshot.onlineEndpoint
            p[Keys.allowOnline] = snapshot.allowOnline
            p[Keys.autoDetect] = snapshot.autoDetectSource
            p[Keys.provider] = snapshot.onlineProvider
            p[Keys.textScale] = snapshot.overlayTextScale
            p[Keys.opacity] = snapshot.overlayOpacity
            p[Keys.bubbleSize] = snapshot.bubbleSizeDp
            p[Keys.autoProfiles] = snapshot.autoAppProfiles
            p[Keys.migrated] = true
        }
    }
}
