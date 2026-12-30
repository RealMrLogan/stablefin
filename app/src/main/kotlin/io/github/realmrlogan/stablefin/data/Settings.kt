package io.github.realmrlogan.stablefin.data

import android.content.Context
import androidx.core.content.edit
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.Session
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class PlayerKind(val label: String) {
    /** ExoPlayer with its own controls and gestures, like the integrated player in the Jellyfin app. */
    @SerialName("Standard")
    Integrated("Integrated"),

    /** Larger buttons, and a line that says where the video plays from. */
    Stablefin("Stablefin"),
}

@Serializable
data class Settings(
    /** The usual size, in megabytes for each hour of video. */
    val megabytesPerHour: Int = 1000,
    /** Null keeps the track the server marks as default. */
    val audioLanguage: String? = null,
    /** Null means no subtitles. */
    val subtitleLanguage: String? = null,
    /** Null fits the resolution to the size. */
    val keepResolution: Resolution? = null,
    val saveToCard: Boolean = true,
    val wifiOnly: Boolean = true,
    val onlyWhileCharging: Boolean = false,
    val keepFreeGigabytes: Int = 2,
    val player: PlayerKind = PlayerKind.Integrated,
    /** Only the integrated player has them. */
    val gestures: Boolean = true,
    /** The last quality chosen while streaming, in bits per second. Null is the original file. */
    val streamBitrate: Int? = 4_000_000,
    /** Look for new versions of the app, and download them. */
    val autoUpdate: Boolean = true,
)

/** Small app-private store. The token is excluded from backups because the manifest turns them off. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("stablefin", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _settings = MutableStateFlow(
        prefs.getString(SETTINGS, null)?.let { runCatching { json.decodeFromString<Settings>(it) }.getOrNull() } ?: Settings(),
    )
    val settings: StateFlow<Settings> = _settings

    private val _session = MutableStateFlow(readSession())
    val session: StateFlow<Session?> = _session

    val deviceId: String = prefs.getString(DEVICE, null)
        ?: UUID.randomUUID().toString().also { id -> prefs.edit { putString(DEVICE, id) } }

    val lastServer: String get() = prefs.getString(SERVER, null).orEmpty()

    var lastUpdateCheck: Long
        get() = prefs.getLong(UPDATE_CHECK, 0)
        set(value) = prefs.edit { putLong(UPDATE_CHECK, value) }

    fun update(change: (Settings) -> Settings) {
        _settings.update(change)
        prefs.edit { putString(SETTINGS, json.encodeToString(_settings.value)) }
    }

    fun signIn(session: Session) {
        prefs.edit {
            putString(SERVER, session.serverUrl)
            putString(USER, session.userId)
            putString(TOKEN, session.token)
        }
        _session.value = session
    }

    fun signOut() {
        prefs.edit {
            remove(USER)
            remove(TOKEN)
        }
        _session.value = null
    }

    private fun readSession(): Session? {
        val server = prefs.getString(SERVER, null) ?: return null
        val user = prefs.getString(USER, null) ?: return null
        val token = prefs.getString(TOKEN, null) ?: return null
        return Session(server, user, token)
    }

    private companion object {
        const val SETTINGS = "settings"
        const val DEVICE = "device"
        const val UPDATE_CHECK = "updateCheck"
        const val SERVER = "server"
        const val USER = "user"
        const val TOKEN = "token"
    }
}
