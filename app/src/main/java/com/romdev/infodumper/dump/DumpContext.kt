package com.romdev.infodumper.dump

import android.content.Context
import com.romdev.infodumper.data.AppSettings
import com.romdev.infodumper.root.RootShell
import com.romdev.infodumper.root.ShellResult
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * One command with optional fallbacks: if [cmd] fails or yields nothing, each entry of [alts]
 * (for example the same data from another file, folder or tool) is tried in order.
 */
class Item(
    val title: String,
    val cmd: String,
    val optional: Boolean = false,
    val timeoutSec: Int = 60,
    val alts: List<String> = emptyList()
)

fun humanSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format("%.1f KB", b / 1024.0)
    else -> String.format("%.1f MB", b / 1024.0 / 1024.0)
}

private val ERR_RE = Regex("(?i)(not found|no such file|can't find service|cannot open|inaccessible|permission denied|unknown command|unknown option|invalid option|no such service|does not exist|unable to|failed to|usage:)")

class DumpShared(
    val app: Context,
    val staging: File,
    val piiEnabled: Boolean,
    val settings: AppSettings,
    val emit: (DumpEvent) -> Unit
) {
    val failures: MutableList<Failure> = Collections.synchronizedList(mutableListOf())
    val written: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
    val fallbackNotes: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val tmpCounter = AtomicInteger()
}

/** Per-category view of the shared dump state. Safe to use from several coroutines at once. */
class DumpContext(
    private val shared: DumpShared,
    val step: String,
    private val onProgress: (Float) -> Unit
) {
    val app: Context get() = shared.app
    val piiEnabled: Boolean get() = shared.piiEnabled
    val settings: AppSettings get() = shared.settings
    val myFiles: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
    private val failCount = AtomicInteger()
    val myFailureCount: Int get() = failCount.get()

    fun progress(f: Float) = onProgress(f)
    fun log(text: String, level: LogLevel = LogLevel.INFO) = shared.emit(DumpEvent.Log(text, level))

    fun fail(what: String, reason: String) {
        shared.failures += Failure("$step / $what", reason)
        failCount.incrementAndGet()
        log("  ! $what: $reason", LogLevel.ERROR)
    }

    fun file(zipPath: String): File {
        val f = File(shared.staging, zipPath)
        f.parentFile?.mkdirs()
        return f
    }

    private fun mark(zipPath: String) {
        shared.written += zipPath
        myFiles += zipPath
    }

    fun writeText(zipPath: String, text: String, append: Boolean = false) {
        val f = file(zipPath)
        if (append) f.appendText(text) else f.writeText(text)
        mark(zipPath)
    }

    fun logWrote(zipPath: String) {
        log("  -> wrote $zipPath (${humanSize(file(zipPath).length())})", LogLevel.OK)
    }

    private fun isGood(r: ShellResult, tmp: File): Boolean {
        if (r.error != null || r.timedOut || r.bytes == 0L) return false
        if (r.exitCode == 127 || r.exitCode == 126) return false
        if (r.bytes < 400) {
            val t = runCatching { tmp.readText() }.getOrDefault("")
            if (ERR_RE.containsMatchIn(t)) return false
        }
        return true
    }

    private fun commit(f: File, append: Boolean, header: String, tmp: File?, footer: String) {
        FileOutputStream(f, append).use { o ->
            if (header.isNotEmpty()) o.write(header.toByteArray())
            tmp?.inputStream()?.use { it.copyTo(o) }
            if (footer.isNotEmpty()) o.write(footer.toByteArray())
        }
    }

    /**
     * Runs [cmd] (then each of [alts] if fallbacks are enabled) as root and writes the first usable
     * output into [zipPath]. Failed attempts leave no trace except a note in the log.
     */
    suspend fun shell(
        zipPath: String,
        cmd: String,
        timeoutSec: Int = 60,
        optional: Boolean = false,
        append: Boolean = false,
        title: String? = null,
        alts: List<String> = emptyList()
    ): Boolean {
        val f = file(zipPath)
        mark(zipPath)
        val label = title ?: cmd.take(60)
        val eff = (timeoutSec * settings.timeoutScale).toInt().coerceAtLeast(5)
        val cands = listOf(cmd) + if (settings.fallbacksEnabled) alts else emptyList()
        for ((i, c) in cands.withIndex()) {
            coroutineContext.ensureActive()
            val tmp = File(shared.staging, ".tmp_${shared.tmpCounter.incrementAndGet()}")
            val r = FileOutputStream(tmp).buffered().use { out ->
                val res = RootShell.execute(c, eff, out)
                out.flush()
                res
            }
            val header = (if (title != null) "===== $title =====\n$ $c\n" else "") +
                (if (i > 0) "# NOTE: primary command failed; fallback #$i was used\n" else "")
            if (isGood(r, tmp)) {
                commit(f, append, header, tmp, "")
                tmp.delete()
                if (i > 0) {
                    shared.fallbackNotes += "$step / $label -> fallback #$i: ${c.take(120)}"
                    log("  ~ $label: primary failed, fallback #$i worked", LogLevel.WARN)
                }
                return true
            }
            if (i < cands.lastIndex) {
                tmp.delete()
                continue
            }
            // Every candidate failed; keep whatever the last one produced.
            val tried = if (cands.size > 1) " (tried ${cands.size} commands)" else ""
            val looksErr = r.bytes in 1..399 && ERR_RE.containsMatchIn(runCatching { tmp.readText() }.getOrDefault(""))
            return when {
                r.error != null -> {
                    commit(f, append, header, tmp, "\n# FAILED: ${r.error}$tried\n"); tmp.delete()
                    fail(label, r.error); false
                }
                r.timedOut -> {
                    commit(f, append, header, tmp, "\n# FAILED: timed out after ${eff}s (partial output kept)$tried\n"); tmp.delete()
                    fail(label, "timed out after ${eff}s (partial output kept)$tried"); false
                }
                r.bytes == 0L && r.exitCode == 0 -> {
                    commit(f, append, header, tmp, "# (empty output)$tried\n"); tmp.delete()
                    log("  - $label: empty output", LogLevel.WARN); true
                }
                r.bytes == 0L || looksErr || r.exitCode == 127 || r.exitCode == 126 -> {
                    val why = "exit ${r.exitCode}" + if (r.stderr.isNotBlank()) ": ${r.stderr.lineSequence().first().take(160)}" else ""
                    if (optional) {
                        commit(f, append, header, tmp, "# not available on this device ($why)$tried\n"); tmp.delete()
                        log("  - $label: not available", LogLevel.WARN); true
                    } else {
                        commit(f, append, header, tmp, "# FAILED: $why$tried\n"); tmp.delete()
                        fail(label, "$why$tried"); false
                    }
                }
                else -> {
                    commit(f, append, header, tmp, ""); tmp.delete(); true
                }
            }
        }
        return false
    }

    /** Several commands into one file, each under a header, each with its own fallbacks. */
    suspend fun sections(zipPath: String, vararg items: Item, reset: Boolean = true) {
        if (reset) file(zipPath).delete()
        for (it in items) {
            shell(zipPath, it.cmd, it.timeoutSec, it.optional, append = true, title = it.title, alts = it.alts)
            writeText(zipPath, "\n", append = true)
        }
        logWrote(zipPath)
    }

    suspend fun single(zipPath: String, cmd: String, timeoutSec: Int = 60, optional: Boolean = false, alts: List<String> = emptyList()) {
        shell(zipPath, cmd, timeoutSec, optional, alts = alts)
        logWrote(zipPath)
    }

    /** First non-empty stdout among [cmds] (primary then fallbacks). */
    suspend fun text(cmd: String, timeoutSec: Int = 30, alts: List<String> = emptyList()): String {
        val cands = listOf(cmd) + if (settings.fallbacksEnabled) alts else emptyList()
        for (c in cands) {
            coroutineContext.ensureActive()
            val t = RootShell.text(c, (timeoutSec * settings.timeoutScale).toInt().coerceAtLeast(5)).second
            if (t.isNotBlank() && !(t.length < 300 && ERR_RE.containsMatchIn(t))) return t
        }
        return ""
    }
}
