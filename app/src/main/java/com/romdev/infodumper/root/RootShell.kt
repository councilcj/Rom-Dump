package com.romdev.infodumper.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

data class ShellResult(
    val exitCode: Int,
    val bytes: Long,
    val stderr: String,
    val timedOut: Boolean,
    val error: String? = null
)

data class RootStatus(val granted: Boolean, val detail: String)

/** Minimal root runner: every command is executed as `su -c <cmd>`. */
object RootShell {
    @Volatile
    private var timeoutBin: Boolean? = null

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    class CapStream(private val limit: Int) : OutputStream() {
        val buf = ByteArrayOutputStream()
        override fun write(b: Int) {
            if (buf.size() < limit) buf.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            val room = limit - buf.size()
            if (room > 0) buf.write(b, off, minOf(room, len))
        }
    }

    private fun exec(full: String, waitSec: Long, sink: OutputStream?): ShellResult {
        val proc = try {
            ProcessBuilder("su", "-c", full).start()
        } catch (e: IOException) {
            return ShellResult(-1, 0, "", false, "Cannot execute su: ${e.message}")
        }
        val bytes = AtomicLong(0)
        val err = StringBuilder()
        val tOut = thread(isDaemon = true, name = "su-out") {
            try {
                val buf = ByteArray(64 * 1024)
                proc.inputStream.use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        sink?.write(buf, 0, n)
                        bytes.addAndGet(n.toLong())
                    }
                }
            } catch (_: IOException) {
            }
        }
        val tErr = thread(isDaemon = true, name = "su-err") {
            try {
                proc.errorStream.bufferedReader().use { r ->
                    val b = CharArray(2048)
                    while (true) {
                        val n = r.read(b)
                        if (n < 0) break
                        synchronized(err) { if (err.length < 4000) err.append(b, 0, n) }
                    }
                }
            } catch (_: IOException) {
            }
        }
        try {
            proc.outputStream.close()
        } catch (_: IOException) {
        }
        val finished = try {
            proc.waitFor(waitSec, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }
        if (!finished) proc.destroyForcibly()
        tOut.join(3000)
        tErr.join(1000)
        val code = if (finished) proc.exitValue() else -1
        val errText = synchronized(err) { err.toString().trim() }
        return ShellResult(code, bytes.get(), errText, timedOut = !finished)
    }

    private fun hasTimeout(): Boolean {
        timeoutBin?.let { return it }
        val r = exec("command -v timeout", 15, null)
        val ok = r.exitCode == 0 && r.bytes > 0
        timeoutBin = ok
        return ok
    }

    /** Runs [cmd] as root, streaming stdout into [sink]. */
    suspend fun execute(cmd: String, timeoutSec: Int = 60, sink: OutputStream? = null): ShellResult =
        withContext(Dispatchers.IO) {
            val useT = hasTimeout()
            val full = if (useT) "timeout -k 3 $timeoutSec sh -c ${q(cmd)}" else cmd
            val r = exec(full, timeoutSec + 10L, sink)
            if (useT && (r.exitCode == 124 || r.exitCode == 137)) r.copy(timedOut = true) else r
        }

    /** Runs [cmd] as root and returns captured stdout (capped at 4 MB). */
    suspend fun text(cmd: String, timeoutSec: Int = 30): Pair<ShellResult, String> {
        val cap = CapStream(4 * 1024 * 1024)
        val r = execute(cmd, timeoutSec, cap)
        return r to cap.buf.toString(Charsets.UTF_8.name()).trim()
    }

    /** Verifies root. May block while the root manager shows its grant prompt. */
    suspend fun checkRoot(): RootStatus = withContext(Dispatchers.IO) {
        val cap = CapStream(4096)
        val r = exec("id", 90, cap)
        val out = cap.buf.toString(Charsets.UTF_8.name()).trim()
        when {
            r.error != null -> RootStatus(false, r.error)
            r.exitCode == 0 && out.contains("uid=0") -> RootStatus(true, out)
            r.timedOut -> RootStatus(false, "Timed out waiting for the root grant prompt")
            else -> RootStatus(false, (r.stderr.ifBlank { out }).ifBlank { "su exited with code ${r.exitCode}" })
        }
    }
}
