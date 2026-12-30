package io.github.realmrlogan.stablefin.stream

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl

/** Can stop loading while playback goes on, to leave a slow connection to the stream that comes next. */
@OptIn(UnstableApi::class)
class PausableLoading : DefaultLoadControl() {
    @Volatile
    var paused = false

    override fun shouldContinueLoading(parameters: LoadControl.Parameters) = !paused && super.shouldContinueLoading(parameters)
}
