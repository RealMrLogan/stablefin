package io.github.realmrlogan.stablefin.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import io.github.realmrlogan.stablefin.core.JellyfinClient
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The sheets with preview pictures of one video, from its download or else from the server. */
class PreviewPictures(private val itemId: String, private val trickplay: Trickplay, private val folder: File?, private val client: () -> JellyfinClient?) {
    // A decoded sheet takes about 11 MB.
    private val recent = LruCache<Int, Bitmap>(3)

    /** Null if there is no such sheet, or no connection. */
    suspend fun sheet(number: Int): Bitmap? = recent[number] ?: load(number)?.also { recent.put(number, it) }

    private suspend fun load(number: Int): Bitmap? = withContext(Dispatchers.IO) {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val saved = folder?.let { file(it, number) }?.takeIf { it.isFile }
        if (saved != null) return@withContext BitmapFactory.decodeFile(saved.path, options)
        try {
            client()?.let { it.stream(it.trickplayUrl(itemId, trickplay.width, number)) { response -> BitmapFactory.decodeStream(response.body.byteStream(), null, options) } }
        } catch (_: IOException) {
            null
        }
    }

    companion object {
        private fun file(folder: File, sheet: Int) = File(folder, "preview-$sheet.jpg")

        /** Keeps every sheet with a download, for use without a connection. */
        suspend fun save(client: JellyfinClient, item: ItemEntity, folder: File) {
            val trickplay = item.trickplay ?: return
            for (sheet in 0 until trickplay.sheets) {
                val target = file(folder, sheet)
                if (target.isFile) continue
                val part = File(folder, "${target.name}.part")
                client.stream(client.trickplayUrl(item.id, trickplay.width, sheet)) { response ->
                    part.outputStream().use { response.body.byteStream().copyTo(it) }
                }
                part.renameTo(target)
            }
        }
    }
}
