package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.crypto.E2eeCryptoManager
import com.example.model.SharedFolder
import com.example.model.SmbConnectionProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.venuShareDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "venushare_settings"
)

data class AppSettings(
    val sharedFolders: List<SharedFolder> = emptyList(),
    val activeFolderId: String? = null,
    val serverPort: Int = 8080,
    val pin: String = "",
    val e2eeEnabled: Boolean = true,
    val autoRotatePinOnStart: Boolean = false,
    val smbProfiles: List<SmbConnectionProfile> = emptyList()
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SHARED_FOLDERS_JSON = stringPreferencesKey("shared_folders_json")
        val ACTIVE_FOLDER_ID = stringPreferencesKey("active_folder_id")
        val SERVER_PORT = intPreferencesKey("server_port")
        val PIN_CODE = stringPreferencesKey("pin_code")
        val E2EE_ENABLED = booleanPreferencesKey("e2ee_enabled")
        val AUTO_ROTATE_PIN = booleanPreferencesKey("auto_rotate_pin")
        val SMB_PROFILES_JSON = stringPreferencesKey("smb_profiles_json")
    }

    val settingsFlow: Flow<AppSettings> = context.venuShareDataStore.data.map { prefs ->
        val activeId = prefs[Keys.ACTIVE_FOLDER_ID]
        val folders = parseSharedFolders(prefs[Keys.SHARED_FOLDERS_JSON], activeId)
        val pin = prefs[Keys.PIN_CODE]?.takeIf { it.length == 4 } ?: ""
        AppSettings(
            sharedFolders = folders,
            activeFolderId = activeId ?: folders.firstOrNull()?.id,
            serverPort = prefs[Keys.SERVER_PORT] ?: 8080,
            pin = pin,
            e2eeEnabled = prefs[Keys.E2EE_ENABLED] ?: true,
            autoRotatePinOnStart = prefs[Keys.AUTO_ROTATE_PIN] ?: false,
            smbProfiles = parseSmbProfiles(prefs[Keys.SMB_PROFILES_JSON])
        )
    }

    suspend fun ensurePinInitialized(): String {
        val current = settingsFlow.first().pin
        if (current.length == 4 && current.all { it.isDigit() }) {
            return current
        }
        val generated = E2eeCryptoManager.generatePin()
        savePin(generated)
        return generated
    }

    suspend fun savePin(pin: String) {
        context.venuShareDataStore.edit { prefs ->
            prefs[Keys.PIN_CODE] = pin
        }
    }

    suspend fun setE2eeEnabled(enabled: Boolean) {
        context.venuShareDataStore.edit { prefs ->
            prefs[Keys.E2EE_ENABLED] = enabled
        }
    }

    suspend fun setAutoRotatePin(enabled: Boolean) {
        context.venuShareDataStore.edit { prefs ->
            prefs[Keys.AUTO_ROTATE_PIN] = enabled
        }
    }

    suspend fun setServerPort(port: Int) {
        context.venuShareDataStore.edit { prefs ->
            prefs[Keys.SERVER_PORT] = port.coerceIn(1024, 65535)
        }
    }

    suspend fun saveSharedFolders(folders: List<SharedFolder>, activeFolderId: String?) {
        context.venuShareDataStore.edit { prefs ->
            prefs[Keys.SHARED_FOLDERS_JSON] = encodeSharedFolders(folders)
            if (activeFolderId != null) {
                prefs[Keys.ACTIVE_FOLDER_ID] = activeFolderId
            } else {
                prefs.remove(Keys.ACTIVE_FOLDER_ID)
            }
        }
    }

    suspend fun saveSmbProfiles(profiles: List<SmbConnectionProfile>) {
        context.venuShareDataStore.edit { prefs ->
            prefs[Keys.SMB_PROFILES_JSON] = encodeSmbProfiles(profiles)
        }
    }

    private fun parseSharedFolders(json: String?, activeId: String?): List<SharedFolder> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { index ->
                val obj = arr.getJSONObject(index)
                val id = obj.getString("id")
                SharedFolder(
                    id = id,
                    uriString = obj.getString("uriString"),
                    displayName = obj.getString("displayName"),
                    itemCount = obj.optInt("itemCount", 0),
                    totalSizeBytes = obj.optLong("totalSizeBytes", 0L),
                    isActive = id == activeId || (activeId == null && index == 0)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeSharedFolders(folders: List<SharedFolder>): String {
        val arr = JSONArray()
        folders.forEach { folder ->
            arr.put(
                JSONObject().apply {
                    put("id", folder.id)
                    put("uriString", folder.uriString)
                    put("displayName", folder.displayName)
                    put("itemCount", folder.itemCount)
                    put("totalSizeBytes", folder.totalSizeBytes)
                }
            )
        }
        return arr.toString()
    }

    private fun parseSmbProfiles(json: String?): List<SmbConnectionProfile> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { index ->
                val obj = arr.getJSONObject(index)
                SmbConnectionProfile(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    host = obj.getString("host"),
                    port = obj.optInt("port", 445),
                    shareName = obj.getString("shareName"),
                    username = obj.optString("username", ""),
                    password = obj.optString("password", ""),
                    domain = obj.optString("domain", ""),
                    useGuest = obj.optBoolean("useGuest", false)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeSmbProfiles(profiles: List<SmbConnectionProfile>): String {
        val arr = JSONArray()
        profiles.forEach { profile ->
            arr.put(
                JSONObject().apply {
                    put("id", profile.id)
                    put("name", profile.name)
                    put("host", profile.host)
                    put("port", profile.port)
                    put("shareName", profile.shareName)
                    put("username", profile.username)
                    put("password", profile.password)
                    put("domain", profile.domain)
                    put("useGuest", profile.useGuest)
                }
            )
        }
        return arr.toString()
    }
}
