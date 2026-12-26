package io.github.realmrlogan.stablefin.download

import android.annotation.SuppressLint
import android.content.Context
import android.os.Environment
import io.github.realmrlogan.stablefin.text.thisDevice
import java.io.File

data class Volume(val root: File, val isCard: Boolean, val freeBytes: Long, val totalBytes: Long) {
    val label: String get() = if (isCard) "microSD card" else "$thisDevice storage".replaceFirstChar(Char::uppercase)
}

/** App-specific folders need no permission and are removed with the app. */
class Volumes(private val context: Context) {
    /** The app's own private folder stands in when the shared storage is not available. */
    fun all(): List<Volume> = shared().ifEmpty { listOf(volume(context.filesDir, isCard = false)) }

    private fun shared(): List<Volume> = context.getExternalFilesDirs(null)
        .filterNotNull()
        .filter { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }
        .mapIndexed { index, dir -> volume(dir, isCard = index > 0 && Environment.isExternalStorageRemovable(dir)) }

    // The suggested alternative counts space the system could free by deleting other apps' caches.
    @SuppressLint("UsableSpace")
    private fun volume(dir: File, isCard: Boolean) = Volume(File(dir, "downloads"), isCard, dir.usableSpace, dir.totalSpace)

    /** Falls back to tablet storage when the card is missing. */
    fun pick(preferCard: Boolean): Volume {
        val volumes = all()
        return volumes.firstOrNull { it.isCard == preferCard } ?: volumes.first()
    }
}
