package org.fossify.gallery.index

import android.content.Context
import android.os.Build
import org.fossify.gallery.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

// Keep the two most recent chunks outside Android backup, independently of both databases.
internal class DiagnosticFiles(dir: File, private val limit: Int = 256 * 1024) {
    private val current = File(dir, "gallery-events.log")
    private val previous = File(dir, "gallery-events.previous.log")

    fun append(line: String) {
        val bytes = (line.take(limit / 4 - 1) + "\n").toByteArray()
        if (current.length() + bytes.size > limit) {
            if (previous.exists()) check(previous.delete())
            check(current.renameTo(previous))
        }
        current.appendBytes(bytes)
    }

    fun snapshot(): String = buildString {
        if (previous.isFile) append(previous.readText())
        if (current.isFile) append(current.readText())
    }
}

// Exception messages can contain paths, URIs or SQL values. Include only types and call sites.
internal fun errorSummary(error: Throwable): String =
    generateSequence(error) { it.cause }.take(3).joinToString(" <- ") { cause ->
        val frames = cause.stackTrace.filter { it.className.startsWith("org.fossify.gallery.") }.take(4)
        cause.javaClass.simpleName + frames.joinToString("") { " at ${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
    }

internal object Diagnostics {
    private val writer = Executors.newSingleThreadExecutor()
    private val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
    private var files: DiagnosticFiles? = null

    fun start(app: Context) {
        writer.execute { runCatching { files = DiagnosticFiles(app.noBackupFilesDir) } }
        event("app start build=index-favorites-2 version=${BuildConfig.VERSION_NAME} sdk=${Build.VERSION.SDK_INT}")
    }

    // Only pass fixed labels, counters and enums. No filenames, paths, queries or device identifiers.
    fun event(message: String, error: Throwable? = null) {
        val now = System.currentTimeMillis()
        writer.execute {
            runCatching {
                val suffix = if (error == null) "" else " error=${errorSummary(error)}"
                files?.append("${date.format(Date(now))} $message$suffix")
            }
        }
    }

    // Call on a worker. The barrier includes all events queued before the export.
    fun snapshot(): String = writer.submit<String> { checkNotNull(files).snapshot() }.get()
}
