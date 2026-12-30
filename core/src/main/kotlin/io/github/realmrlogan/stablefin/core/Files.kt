package io.github.realmrlogan.stablefin.core

import java.io.File
import java.io.IOException
import java.io.InputStream

/** The name under which a file is written until it is complete. */
internal val File.unfinished: File get() = File("$path.part")

internal fun File.moveInto(target: File) {
    if (!renameTo(target)) throw StorageException("Cannot save ${target.name}")
}

/** Writes the whole text or nothing, even if the app is stopped halfway. */
internal fun File.replaceWith(text: String) {
    onStorage { unfinished.writeText(text) }
    unfinished.moveInto(this)
}

/** Java reports a full disk and a lost connection alike. This tells them apart, for [write] steps that only touch the disk. */
internal inline fun <T> onStorage(write: () -> T): T = try {
    write()
} catch (e: IOException) {
    throw StorageException("Cannot write to the storage", e)
}

/** Copies a download into this file. Only trouble with writing becomes a [StorageException]. */
internal fun File.receive(input: InputStream) {
    val out = onStorage { outputStream() }
    try {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            onStorage { out.write(buffer, 0, count) }
        }
    } finally {
        onStorage { out.close() }
    }
}
