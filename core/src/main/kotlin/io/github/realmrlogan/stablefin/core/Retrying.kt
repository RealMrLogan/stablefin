package io.github.realmrlogan.stablefin.core

import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Retries network trouble, starting over at the shortest delay for every new step. */
internal class Retrying(private val delaysMs: List<Long>) {
    suspend operator fun <T> invoke(onRetry: suspend () -> Unit = {}, block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (!e.isWorthRetrying() || attempt >= delaysMs.size) throw e
                onRetry()
                delay(delaysMs[attempt++])
            }
        }
    }
}

internal fun IOException.isWorthRetrying(): Boolean = when (this) {
    is LowSpaceException, is StorageException, is TranscodeRefusedException, is SourceChangedException -> false
    is HttpException -> !isDenied
    else -> true
}
