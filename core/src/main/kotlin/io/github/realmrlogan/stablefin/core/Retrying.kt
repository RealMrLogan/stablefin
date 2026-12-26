package io.github.realmrlogan.stablefin.core

import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Retries network trouble, starting over at the shortest delay for every new step. */
internal class Retrying(private val delaysMs: List<Long>) {
    suspend operator fun invoke(onRetry: suspend () -> Unit = {}, block: suspend () -> Unit) {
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
    is LowSpaceException, is TranscodeRefusedException, is SourceChangedException -> false
    is HttpException -> !isDenied
    else -> true
}
