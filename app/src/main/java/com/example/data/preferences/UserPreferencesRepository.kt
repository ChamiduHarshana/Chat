package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.blueChatDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bluechat_user_prefs"
)

data class UserPreferences(
    val displayName: String = "",
    val age: String = "",
    val phoneNumber: String = "",
    val avatarLocalPath: String? = null,
    val hidePhoneNumber: Boolean = true,
    val hasCompletedOnboarding: Boolean = false,
    val autoReconnect: Boolean = true,
    val ghostMode: Boolean = false
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val AGE = stringPreferencesKey("age")
        val PHONE_NUMBER = stringPreferencesKey("phone_number")
        val AVATAR_LOCAL_PATH = stringPreferencesKey("avatar_local_path")
        val HIDE_PHONE_NUMBER = booleanPreferencesKey("hide_phone_number")
        val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val GHOST_MODE = booleanPreferencesKey("ghost_mode")
    }

    val userPreferences: Flow<UserPreferences> = context.blueChatDataStore.data.map { prefs ->
        UserPreferences(
            displayName = prefs[Keys.DISPLAY_NAME] ?: "",
            age = prefs[Keys.AGE] ?: "",
            phoneNumber = prefs[Keys.PHONE_NUMBER] ?: "",
            avatarLocalPath = prefs[Keys.AVATAR_LOCAL_PATH],
            hidePhoneNumber = prefs[Keys.HIDE_PHONE_NUMBER] ?: true,
            hasCompletedOnboarding = prefs[Keys.HAS_COMPLETED_ONBOARDING] ?: false,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            ghostMode = prefs[Keys.GHOST_MODE] ?: false
        )
    }

    suspend fun saveProfileAndCompleteOnboarding(
        displayName: String,
        age: String,
        phoneNumber: String,
        avatarLocalPath: String?,
        hidePhoneNumber: Boolean
    ) {
        context.blueChatDataStore.edit { prefs ->
            prefs[Keys.DISPLAY_NAME] = displayName.trim()
            prefs[Keys.AGE] = age.trim()
            prefs[Keys.PHONE_NUMBER] = phoneNumber.trim()
            if (avatarLocalPath != null) {
                prefs[Keys.AVATAR_LOCAL_PATH] = avatarLocalPath
            }
            prefs[Keys.HIDE_PHONE_NUMBER] = hidePhoneNumber
            prefs[Keys.HAS_COMPLETED_ONBOARDING] = true
        }
    }

    suspend fun updateProfile(
        displayName: String,
        age: String,
        phoneNumber: String,
        avatarLocalPath: String?,
        hidePhoneNumber: Boolean
    ) {
        context.blueChatDataStore.edit { prefs ->
            prefs[Keys.DISPLAY_NAME] = displayName.trim()
            prefs[Keys.AGE] = age.trim()
            prefs[Keys.PHONE_NUMBER] = phoneNumber.trim()
            if (avatarLocalPath != null) {
                prefs[Keys.AVATAR_LOCAL_PATH] = avatarLocalPath
            }
            prefs[Keys.HIDE_PHONE_NUMBER] = hidePhoneNumber
        }
    }

    suspend fun setHidePhoneNumber(hide: Boolean) {
        context.blueChatDataStore.edit { prefs ->
            prefs[Keys.HIDE_PHONE_NUMBER] = hide
        }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.blueChatDataStore.edit { prefs ->
            prefs[Keys.AUTO_RECONNECT] = enabled
        }
    }

    suspend fun setGhostMode(enabled: Boolean) {
        context.blueChatDataStore.edit { prefs ->
            prefs[Keys.GHOST_MODE] = enabled
        }
    }
}
