package com.example.data.local

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AudioFormatType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "miqass_prefs")

@Immutable
data class UserPreferences(
  val isDarkMode: Boolean = false,           // Light mode default
  val languageCode: String = "ar",           // Arabic RTL default
  val defaultAudioMode: Boolean = false,
  val defaultVideoHeight: Int = 720,
  val defaultAudioFormat: AudioFormatType = AudioFormatType.MP3_192,
  val autoUpdateEngine: Boolean = true,
  val autoUpdateWifiOnly: Boolean = true,
  val lastEngineUpdateMillis: Long = 0L,
  val accurateCutsDefault: Boolean = false,
  val maxConcurrentDownloads: Int = 2,
  val reduce3DEffects: Boolean = false,
  val autoReduced3DEffects: Boolean = false,
)

class PreferencesRepository(private val context: Context) {
  private object Keys {
    val DARK_MODE = booleanPreferencesKey("dark_mode")
    val LANGUAGE_CODE = stringPreferencesKey("language_code")
    val DEFAULT_AUDIO_MODE = booleanPreferencesKey("default_audio_mode")
    val DEFAULT_VIDEO_HEIGHT = intPreferencesKey("default_video_height")
    val DEFAULT_AUDIO_FORMAT = stringPreferencesKey("default_audio_format")
    val AUTO_UPDATE_ENGINE = booleanPreferencesKey("auto_update_engine")
    val AUTO_UPDATE_WIFI_ONLY = booleanPreferencesKey("auto_update_wifi_only")
    val LAST_ENGINE_UPDATE = longPreferencesKey("last_engine_update")
    val ACCURATE_CUTS_DEFAULT = booleanPreferencesKey("accurate_cuts_default")
    val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
    val REDUCE_3D_EFFECTS = booleanPreferencesKey("reduce_3d_effects")
    val AUTO_REDUCED_3D_EFFECTS = booleanPreferencesKey("auto_reduced_3d_effects")
  }

  val preferences: Flow<UserPreferences> =
    context.dataStore.data.map { prefs ->
      val audioFmtName = prefs[Keys.DEFAULT_AUDIO_FORMAT]
      val audioFmt =
        AudioFormatType.entries.firstOrNull { it.name == audioFmtName } ?: AudioFormatType.MP3_192
      UserPreferences(
        isDarkMode = prefs[Keys.DARK_MODE] ?: false,
        languageCode = prefs[Keys.LANGUAGE_CODE] ?: "ar",
        defaultAudioMode = prefs[Keys.DEFAULT_AUDIO_MODE] ?: false,
        defaultVideoHeight = prefs[Keys.DEFAULT_VIDEO_HEIGHT] ?: 720,
        defaultAudioFormat = audioFmt,
        autoUpdateEngine = prefs[Keys.AUTO_UPDATE_ENGINE] ?: true,
        autoUpdateWifiOnly = prefs[Keys.AUTO_UPDATE_WIFI_ONLY] ?: true,
        lastEngineUpdateMillis = prefs[Keys.LAST_ENGINE_UPDATE] ?: 0L,
        accurateCutsDefault = prefs[Keys.ACCURATE_CUTS_DEFAULT] ?: false,
        maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT_DOWNLOADS] ?: 2).coerceIn(1, 5),
        reduce3DEffects = prefs[Keys.REDUCE_3D_EFFECTS] ?: false,
        autoReduced3DEffects = prefs[Keys.AUTO_REDUCED_3D_EFFECTS] ?: false,
      )
    }

  suspend fun setDarkMode(enabled: Boolean) {
    context.dataStore.edit { it[Keys.DARK_MODE] = enabled }
  }

  suspend fun setLanguageCode(code: String) {
    context.dataStore.edit { it[Keys.LANGUAGE_CODE] = code }
  }

  suspend fun setDefaultAudioMode(audio: Boolean) {
    context.dataStore.edit { it[Keys.DEFAULT_AUDIO_MODE] = audio }
  }

  suspend fun setDefaultVideoHeight(height: Int) {
    context.dataStore.edit { it[Keys.DEFAULT_VIDEO_HEIGHT] = height }
  }

  suspend fun setDefaultAudioFormat(format: AudioFormatType) {
    context.dataStore.edit { it[Keys.DEFAULT_AUDIO_FORMAT] = format.name }
  }

  suspend fun setAutoUpdateEngine(enabled: Boolean) {
    context.dataStore.edit { it[Keys.AUTO_UPDATE_ENGINE] = enabled }
  }

  suspend fun setAutoUpdateWifiOnly(wifiOnly: Boolean) {
    context.dataStore.edit { it[Keys.AUTO_UPDATE_WIFI_ONLY] = wifiOnly }
  }

  suspend fun setLastEngineUpdateMillis(millis: Long) {
    context.dataStore.edit { it[Keys.LAST_ENGINE_UPDATE] = millis }
  }

  suspend fun setAccurateCutsDefault(accurate: Boolean) {
    context.dataStore.edit { it[Keys.ACCURATE_CUTS_DEFAULT] = accurate }
  }

  suspend fun setMaxConcurrentDownloads(limit: Int) {
    context.dataStore.edit { it[Keys.MAX_CONCURRENT_DOWNLOADS] = limit.coerceIn(1, 5) }
  }

  suspend fun setReduce3DEffects(enabled: Boolean, autoTriggered: Boolean = false) {
    context.dataStore.edit {
      it[Keys.REDUCE_3D_EFFECTS] = enabled
      it[Keys.AUTO_REDUCED_3D_EFFECTS] = if (enabled) autoTriggered else false
    }
  }
}
