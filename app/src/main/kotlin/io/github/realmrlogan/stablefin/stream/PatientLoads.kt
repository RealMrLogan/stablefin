package io.github.realmrlogan.stablefin.stream

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo

/**
 * Keeps trying while the connection is away, so that playback goes on by itself from what is already loaded. Gives up
 * where trying again cannot help: the server has answered, and refuses.
 */
@OptIn(UnstableApi::class)
class PatientLoads : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(dataType: Int) = Int.MAX_VALUE

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val answer = (loadErrorInfo.exception as? InvalidResponseCodeException)?.responseCode
        return when {
            answer != null && answer < 500 -> C.TIME_UNSET
            answer != null && loadErrorInfo.errorCount > MOST_FAILURES -> C.TIME_UNSET
            else -> super.getRetryDelayMsFor(loadErrorInfo)
        }
    }

    /** All variants come from the same server, so another one would not be more reachable. */
    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? = null

    private companion object {
        const val MOST_FAILURES = 6
    }
}
