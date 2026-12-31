package io.github.realmrlogan.stablefin.data

import coil3.key.Keyer as CoilKeyer
import coil3.map.Mapper as CoilMapper
import coil3.request.Options
import io.github.realmrlogan.stablefin.core.JellyfinClient

/** A poster, a still, or with [backdrop] a wide picture. It is named by item, so cached copies stay valid when the server address or the token changes. */
data class PosterImage(val itemId: String, val tag: String?, val size: Size, val backdrop: Boolean = false) {
    enum class Size(val widthPx: Int) { Small(240), Large(600), Thumb(480), Wide(1280) }

    class Keyer : CoilKeyer<PosterImage> {
        override fun key(data: PosterImage, options: Options) = "${data.itemId}-${data.tag}-${data.size}"
    }

    /** With no session the address is empty and the request fails, which shows the text placeholder. */
    class Mapper(private val client: () -> JellyfinClient?) : CoilMapper<PosterImage, String> {
        override fun map(data: PosterImage, options: Options): String? =
            if (data.tag == null) null else client()?.imageUrl(data.itemId, data.tag, data.size.widthPx, data.backdrop)
    }
}
