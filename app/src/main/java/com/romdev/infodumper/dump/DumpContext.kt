package com.romdev.infodumper.dump

import android.content.Context
import com.romdev.infodumper.root.RootShell
import java.io.File
import java.io.FileOutputStream

class Item(
    val title: String,
    val cmd: String,
    val optional: Boolean = false,
    val timeoutSec: Int = 60
)

fun humanSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format("%.1f KB", b / 1024.0)
    else -> String.format("%.1f MB", b / 1024.0 / 1024.0)
}

class DumpContext(
    val app: Context,
    val staging: File,
    val piiEnabled: Boolean,
    private val emit: (DumpEvent) -> Unit
) {
    val failures = mutableListOf<Failure>()
    var currentStep: String = ""
    private val written = linkedSetOf<String>()
    val writtenFiles: Set<String> get() = written

    fun log(text: String, level: LogLevel = LogLevel.INFO) = emit(DumpEvent.Log(text, level))

    fun fail(what: String, reason: String) {
        failures += Failure("$currentStep / $what", reason)
        log("  ! $what: $reason", LogLevel.ERROR)
    }

    fun file(zipPath: String): File {
        val f = File(staging, zipPath)
        f.parentFile?.mkdirs()
        return f
    }

    fun writeText(zipPath: String, text: String, append: Boolean = false) {
        val f = file(zipPath)
        if (append) f.appendText(text) else f.writeText(text)
        written += zipPath
    }

    fun logWrote(zipPath: String) {
        log("  -> wrote $zipPath (${humanSize(file(zipPath).length())})", LogLevel.OK)
    }

    /** Runs a root command and appends/writes its stdout into [zipPath]. */
    suspend fun shell(
        zipPath: String,
        cmd: String,
        timeoutSec: Int = 60,
        optional: Boolean = false,
        append: Boolean = false,
        title: String? = null
    ): Boolean {
        val f = file(zipPath)
        written += zipPath
        val r = FileOutputStream(f, append).buffered().use { out ->
            if (title != null) out.write("===== $title =====\n$ $cmd\n".toByteArray())
            val res = RootShell.execute(cmd, timeoutSec, out)
            out.flush()
            res
        }
        val label = title ?: cmd.take(60)
        return when {
            r.error != null -> {
                f.appendText("\n# FAILED: ${r.error}\n")
                fail(label, r.error)
                false
            }
            r.timedOut -> {
                f.appendText("\n# FAILED: timed out after ${timeoutSec}s (partial output kept)\n")
                fail(label, "timed out after ${timeoutSec}s (partial output kept)")
                false
            }
            r.exitCode != 0 && r.bytes == 0L -> {
                val why = "exit ${r.exitCode}" + if (r.stderr.isNotBlank()) ": ${r.stderr.lineSequence().first().take(160)}" else ""
                if (optional) {
                    f.appendText("# not available on this device ($why)\n")
                    log("  - $label: not available", LogLevel.WARN)
                    true
                } else {
                    f.appendText("# FAILED: $why\n")
                    fail(label, why)
                    false
                }
            }
            else -> {
                if (r.bytes == 0L) {
                    f.appendText("# (empty output)\n")
                    log("  - $label: empty output", LogLevel.WARN)
                }
                true
            }
        }
    }

    /** Several commands into one file, each under a header. */
    suspend fun sections(zipPath: String, vararg items: Item, reset: Boolean = true) {
        if (reset) file(zipPath).delete()
        for (it in items) {
            shell(zipPath, it.cmd, it.timeoutSec, it.optional, append = true, title = it.title)
            writeText(zipPath, "\n", append = true)
        }
        logWrote(zipPath)
    }

    suspend fun single(zipPath: String, cmd: String, timeoutSec: Int = 60, optional: Boolean = false) {
        shell(zipPath, cmd, timeoutSec, optional)
        logWrote(zipPath)
    }

    suspend fun text(cmd: String, timeoutSec: Int = 30): String = RootShell.text(cmd, timeoutSec).second
}
