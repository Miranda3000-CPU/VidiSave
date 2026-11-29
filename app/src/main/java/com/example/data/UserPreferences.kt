package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "vidisave_prefs")

data class UserSettings(
    val autoSaveToGallery: Boolean = true,
    val preferredQuality: VideoQuality = VideoQuality.HD
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val AUTO_SAVE_GALLERY = booleanPreferencesKey("auto_save_gallery")
        val PREFERRED_QUALITY = stringPreferencesKey("preferred_quality")
    }

    val settings: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val autoSave = prefs[Keys.AUTO_SAVE_GALLERY] ?: true
        val qualityStr = prefs[Keys.PREFERRED_QUALITY] ?: VideoQuality.HD.name
        val quality = VideoQuality.entries.firstOrNull { it.name == qualityStr } ?: VideoQuality.HD
        UserSettings(
            autoSaveToGallery = autoSave,
            preferredQuality = quality
        )
    }

    suspend fun setAutoSaveToGallery(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_SAVE_GALLERY] = enabled
        }
    }

    suspend fun setPreferredQuality(quality: VideoQuality) {
        context.dataStore.edit { prefs ->
            prefs[Keys.PREFERRED_QUALITY] = quality.name
        }
    }
}
