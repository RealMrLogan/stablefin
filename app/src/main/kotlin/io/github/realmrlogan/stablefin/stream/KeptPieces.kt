package io.github.realmrlogan.stablefin.stream

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/** Gives the player the pieces that were loaded before it asked for them, and everything else from [others]. */
@OptIn(UnstableApi::class)
class KeptPieces(private val others: DataSource.Factory) : DataSource.Factory {
    /** The bytes of each piece by its address. Set on the main thread and read while loading. */
    @Volatile
    var pieces: Map<String, ByteArray> = emptyMap()

    override fun createDataSource(): DataSource = Source(others.createDataSource())

    private inner class Source(private val other: DataSource) : DataSource {
        private var current = other

        override fun addTransferListener(transferListener: TransferListener) = other.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long {
            current = pieces[dataSpec.uri.toString()]?.let(::ByteArrayDataSource) ?: other
            return current.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = current.read(buffer, offset, length)

        override fun getUri() = current.uri

        override fun getResponseHeaders() = current.responseHeaders

        override fun close() = current.close()
    }
}
