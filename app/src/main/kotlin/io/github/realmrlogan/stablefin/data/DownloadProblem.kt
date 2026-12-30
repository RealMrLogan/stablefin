package io.github.realmrlogan.stablefin.data

/**
 * Why a download waits or failed. The database keeps the name, and the page chooses the words, so a name must never
 * change. Older versions of the app saved whole sentences instead.
 */
enum class DownloadProblem {
    ServerAway, StorageAway, SignInExpired, NoAnswer, NoSpace, StorageRefused, SourceChanged, ConversionRefused, NotAllowed, Gone;

    companion object {
        fun of(saved: String?): DownloadProblem? = entries.firstOrNull { it.name == saved }
    }
}
