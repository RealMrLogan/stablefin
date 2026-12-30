package io.github.realmrlogan.stablefin.crash

import android.os.Build
import android.util.Log
import io.github.realmrlogan.stablefin.BuildConfig
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Keeps a report of the last crash in [file]. It stays on this device until someone shares it. */
class CrashReports(private val file: File) {
    private val _report = MutableStateFlow<String?>(null)

    /** What to share about the last crash, or null if there is nothing new. */
    val report: StateFlow<String?> = _report

    /** Writes the report first, and then lets Android close the app as usual. */
    fun watch() {
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file.writeText(crashReport(error, thread.name))
            } catch (e: IOException) {
                Log.w("CrashReports", "Report not saved", e)
            }
            usual?.uncaughtException(thread, error)
        }
    }

    fun load() {
        _report.value = file.takeIf { it.isFile }?.readText()
    }

    fun forget() {
        file.delete()
        _report.value = null
    }
}

/** Holds nothing about the person: addresses of servers and ids of videos are taken out. */
internal fun crashReport(error: Throwable, thread: String): String = """
    |Stablefin ${BuildConfig.VERSION_NAME}
    |Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}
    |${Instant.now()}, thread $thread
    |
    |${withoutPersonalData(error.stackTraceToString())}
""".trimMargin().take(MOST_CHARACTERS)

internal fun withoutPersonalData(text: String): String = text
    .replace(Regex("https?://\\S+"), "<address>")
    .replace(Regex("\"[^\"\\n]*\""), "\"<text>\"")
    .replace(Regex("(?:[\\w-]+\\.)*[\\w-]*/?\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d+)?"), "<address>")
    .replace(Regex("(?i)(unable to resolve host|failed to connect to) \\S+"), "$1 <address>")
    .replace(Regex("\\b[0-9a-fA-F]{8}-?(?:[0-9a-fA-F]{4}-?){3}[0-9a-fA-F]{12}\\b"), "<id>")

private const val MOST_CHARACTERS = 60_000
