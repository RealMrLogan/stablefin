package io.github.realmrlogan.stablefin.core

import java.io.File
import java.io.IOException

/** The name under which a file is written until it is complete. */
internal val File.unfinished: File get() = File("$path.part")

internal fun File.moveInto(target: File) {
    if (!renameTo(target)) throw IOException("Cannot save ${target.name}")
}

/** Writes the whole text or nothing, even if the app is stopped halfway. */
internal fun File.replaceWith(text: String) {
    unfinished.writeText(text)
    unfinished.moveInto(this)
}
