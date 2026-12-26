package io.github.realmrlogan.stablefin.download

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.os.Environment
import java.io.File

/** What to call this device in the app's texts. Reads the whole screen, so split screen does not change it. */
val thisDevice: String
    get() = if (Resources.getSystem().configuration.smallestScreenWidthDp < 600) "phone" else "tablet"

data class Volume(val root: File, val isCard: Boolean, val freeBytes: Long, val totalBytes: Long) {
    val label: String get() = if (isCard) "microSD card" else "$thisDevice storage".replaceFirstChar(Char::uppercase)
}

/** App-specific folders need no permission and are removed with the app. */
class Volumes(private val context: Context) {
    // The suggested alternative counts space the system could free by deleting other apps' caches.
    @SuppressLint("UsableSpace")
    fun all(): List<Volume> = context.getExternalFilesDirs(null)
        .filterNotNull()
        .filter { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }
        .mapIndexed { index, dir ->
            Volume(
                root = File(dir, "downloads"),
                isCard = index > 0 && Environment.isExternalStorageRemovable(dir),
                freeBytes = dir.usableSpace,
                totalBytes = dir.totalSpace,
            )
        }

    /** Falls back to tablet storage when the card is missing. */
    fun pick(preferCard: Boolean): Volume? {
        val volumes = all()
        return volumes.firstOrNull { it.isCard == preferCard } ?: volumes.firstOrNull()
    }
}
