package io.github.realmrlogan.stablefin.update

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import io.github.realmrlogan.stablefin.BuildConfig
import io.github.realmrlogan.stablefin.core.Releases
import io.github.realmrlogan.stablefin.data.SettingsStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

sealed interface UpdateState {
    data object Unknown : UpdateState

    data object Checking : UpdateState

    data object Latest : UpdateState

    data object Failed : UpdateState

    /** Downloaded, and only waiting for a tap. */
    data class Ready(val version: String) : UpdateState
}

/**
 * Keeps the app up to date from its GitHub releases. The new version is downloaded ahead of time. Installing needs a
 * tap, because Android asks before an app may replace itself, and because the update closes the app.
 */
class Updates(
    private val app: Application,
    private val releases: Releases,
    private val settings: SettingsStore,
    private val mayDownload: () -> Boolean,
) {
    private val mutex = Mutex()
    private val folder = app.filesDir.resolve(FOLDER)
    private val file = folder.resolve("stablefin.apk")
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val state: StateFlow<UpdateState> = _state

    /** Runs each time the app opens, but asks GitHub only once or twice a day. */
    suspend fun checkSometimes() {
        val found = mutex.withLock { showDownloaded() }
        val now = System.currentTimeMillis()
        val waited = now - settings.lastUpdateCheck
        if (!settings.settings.value.autoUpdate || !mayDownload() || waited in 0 until CHECK_EVERY_MS) return
        // The person did not ask, so a failure stays quiet and the next start tries again.
        val before = if (found) _state.value else UpdateState.Unknown
        check()
        if (_state.value == UpdateState.Failed) _state.value = before
    }

    suspend fun check() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val ready = _state.value as? UpdateState.Ready
            if (ready == null) _state.value = UpdateState.Checking
            _state.value = try {
                val release = releases.latest()
                settings.lastUpdateCheck = System.currentTimeMillis()
                when {
                    release == null || !release.isNewerThan(ready?.version ?: BuildConfig.VERSION_NAME) -> ready ?: UpdateState.Latest
                    else -> {
                        folder.mkdirs()
                        releases.download(release, file)
                        downloadedVersion()?.let(UpdateState::Ready) ?: UpdateState.Failed
                    }
                }
            } catch (e: IOException) {
                Log.i(TAG, "No update: $e")
                ready ?: UpdateState.Failed
            } catch (e: SerializationException) {
                Log.w(TAG, "GitHub sent something unexpected", e)
                ready ?: UpdateState.Failed
            }
        }
    }

    /** Hands the file to Android, which asks for permission, replaces the app and offers to open it again. */
    fun install() {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(intent)
    }

    /** Offers a file from an earlier start, and deletes it once it is installed. */
    private suspend fun showDownloaded(): Boolean = withContext(Dispatchers.IO) {
        val version = downloadedVersion()
        if (version != null) _state.value = UpdateState.Ready(version) else folder.deleteRecursively()
        version != null
    }

    /** Null unless the file is a newer version of this very app. */
    private fun downloadedVersion(): String? {
        if (!file.isFile) return null
        val info = app.packageManager.getPackageArchiveInfo(file.path, 0) ?: return null
        val newer = info.packageName == app.packageName && PackageInfoCompat.getLongVersionCode(info) > BuildConfig.VERSION_CODE
        return info.versionName.takeIf { newer }
    }

    private companion object {
        const val TAG = "Updates"
        const val FOLDER = "update"
        const val CHECK_EVERY_MS = 12 * 3_600_000L
    }
}
