package io.github.realmrlogan.stablefin.core

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

@Serializable
private data class ReleaseDto(val tagName: String, val assets: List<AssetDto> = emptyList())

@Serializable
private data class AssetDto(val name: String, val browserDownloadUrl: String, val digest: String? = null)

/** A published version of the app. [sha256] is the checksum GitHub made when the file was uploaded. */
data class AppRelease(val version: String, val fileUrl: String, val sha256: String?) {
    /** Compares number by number, so that 0.10.0 is newer than 0.9.0. */
    fun isNewerThan(other: String): Boolean {
        val mine = numbers(version)
        val theirs = numbers(other)
        for (i in 0 until maxOf(mine.size, theirs.size)) {
            val difference = mine.getOrElse(i) { 0 } - theirs.getOrElse(i) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }

    private fun numbers(version: String) = version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
}

/** Reads the releases of the app on GitHub. Needs no account, and sends nothing about the person or their server. */
class Releases(private val http: OkHttpClient, private val latestUrl: String = LATEST) {
    /** Null if nothing with an app file has been released. Drafts and pre-releases do not count. */
    suspend fun latest(): AppRelease? {
        val text = get(latestUrl) { if (it.code == 404) null else it.checked().body.string() } ?: return null
        return parse(text)
    }

    /** Fetches the app file to [target], which only exists afterwards if the file arrived complete. */
    suspend fun download(release: AppRelease, target: File) {
        val part = File(target.path + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        get(release.fileUrl) { response ->
            part.outputStream().use { out ->
                val input = response.checked().body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                    out.write(buffer, 0, count)
                }
            }
        }
        val sum = digest.digest().joinToString("") { "%02x".format(it) }
        if ((release.sha256 != null && !sum.equals(release.sha256, ignoreCase = true)) || !part.renameTo(target)) {
            part.delete()
            throw IOException("The update did not arrive in one piece")
        }
    }

    private suspend fun <T> get(url: String, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).await().use(read)
    }

    private fun Response.checked(): Response = apply { if (!isSuccessful) throw HttpException(code, request.url.encodedPath) }

    companion object {
        private const val LATEST = "https://api.github.com/repos/RealMrLogan/stablefin/releases/latest"

        @OptIn(ExperimentalSerializationApi::class)
        private val json = Json {
            ignoreUnknownKeys = true
            namingStrategy = JsonNamingStrategy.SnakeCase
        }

        internal fun parse(text: String): AppRelease? {
            val release = json.decodeFromString<ReleaseDto>(text)
            val file = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return null
            return AppRelease(release.tagName.removePrefix("v"), file.browserDownloadUrl, file.digest?.removePrefix("sha256:"))
        }
    }
}
