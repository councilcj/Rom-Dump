package com.romdev.infodumper.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

internal fun shq(s: String) = "'" + s.replace("'", "'\\''") + "'"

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

private val watchdog = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "rd-watchdog").apply { isDaemon = true } }

private fun indexOf(hay: ByteArray, len: Int, needle: ByteArray): Int {
    if (needle.isEmpty() || len < needle.size) return -1
    val first = needle[0]
    var i = 0
    val last = len - needle.size
    while (i <= last) {
        if (hay[i] == first) {
            var j = 1
            while (j < needle.size && hay[i + j] == needle[j]) j++
            if (j == needle.size) return i
        }
        i++
    }
    return -1
}

/** One long-lived `su` shell. Commands are framed with a unique end marker that also carries the exit code. */
internal class RootSession(val id: Int, private val useTimeoutBin: Boolean) {
    private var proc: Process? = null
    private var out: OutputStream? = null
    private var inp: InputStream? = null
    @Volatile var broken = false
    private var seq = 0
    private var errPath = "/dev/null"

    fun start(): Boolean = try {
        val p = ProcessBuilder("su").start()
        proc = p
        out = p.outputStream
        inp = p.inputStream
        thread(isDaemon = true, name = "su-drain-$id") {
            try {
                p.errorStream.use { s ->
                    val b = ByteArray(4096)
                    while (s.read(b) >= 0) {
                    }
                }
            } catch (_: IOException) {
            }
        }
        val r = run("echo rd_ok", 30, null, fetchErr = false)
        val ok = r.error == null && r.exitCode == 0 && r.bytes > 0
        if (ok) {
            val c = CapStream(16)
            run("[ -w /data/local/tmp ] && echo y", 10, c, fetchErr = false)
            if (c.buf.toString(Charsets.UTF_8.name()).trim() == "y") errPath = "/data/local/tmp/.rd_err_$id"
        }
        ok
    } catch (e: Exception) {
        false
    }

    fun kill() {
        broken = true
        try {
            proc?.destroyForcibly()
        } catch (_: Exception) {
        }
        try {
            out?.close()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun run(cmd: String, timeoutSec: Int, sink: OutputStream?, fetchErr: Boolean = true, errTarget: String? = null): ShellResult {
        val o = out
        val ins = inp
        if (o == null || ins == null || broken) return ShellResult(-1, 0, "", false, "root session not available")
        val target = errTarget ?: errPath
        val marker = "__RDEND_${id}_${++seq}_${java.lang.Long.toString(System.nanoTime(), 36)}__:"
        val mb = ("\n" + marker).toByteArray(Charsets.ISO_8859_1)
        val inner = if (useTimeoutBin) "timeout -k 3 $timeoutSec sh -c ${shq(cmd)}" else "sh -c ${shq(cmd)}"
        val line = "( $inner ) </dev/null 2>$target; echo; echo \"$marker\$?\"\n"
        val timedFlag = AtomicBoolean(false)
        val task = watchdog.schedule({ timedFlag.set(true); kill() }, timeoutSec + 20L, TimeUnit.SECONDS)
        var total = 0L
        var exit = -1
        var found = false
        try {
            try {
                o.write(line.toByteArray())
                o.flush()
            } catch (e: IOException) {
                broken = true
                return ShellResult(-1, 0, "", false, "root session write failed: ${e.message}")
            }
            val hold = mb.size + 24
            val buf = ByteArray(65536)
            var acc = ByteArray(hold + buf.size + 64)
            var len = 0
            while (!found) {
                val n = try {
                    ins.read(buf)
                } catch (e: IOException) {
                    -1
                }
                if (n < 0) {
                    broken = true
                    break
                }
                if (len + n > acc.size) acc = acc.copyOf(maxOf(acc.size * 2, len + n))
                System.arraycopy(buf, 0, acc, len, n)
                len += n
                val idx = indexOf(acc, len, mb)
                if (idx >= 0) {
                    val after = idx + mb.size
                    var nl = -1
                    for (i in after until len) if (acc[i] == '\n'.code.toByte()) {
                        nl = i
                        break
                    }
                    if (nl < 0) continue
                    sink?.write(acc, 0, idx)
                    total += idx
                    exit = String(acc, after, nl - after, Charsets.ISO_8859_1).trim().toIntOrNull() ?: -1
                    found = true
                } else {
                    val safe = len - hold
                    if (safe > 0) {
                        sink?.write(acc, 0, safe)
                        total += safe
                        System.arraycopy(acc, safe, acc, 0, len - safe)
                        len -= safe
                    }
                }
            }
        } finally {
            task.cancel(false)
        }
        if (!found) {
            broken = true
            val to = timedFlag.get()
            return ShellResult(-1, total, "", to, if (to) null else "root session ended unexpectedly")
        }
        val timedOut = useTimeoutBin && (exit == 124 || exit == 137)
        var err = ""
        if (fetchErr && target != "/dev/null" && (exit != 0 || total == 0L)) {
            val cap = CapStream(400)
            run("head -c 300 $target", 10, cap, fetchErr = false, errTarget = "/dev/null")
            err = cap.buf.toString(Charsets.UTF_8.name()).trim()
        }
        return ShellResult(exit, total, err, timedOut)
    }
}

/**
 * Root access. During a dump a pool of persistent `su` shells executes commands (no per-command su spawn);
 * if a persistent shell can't be opened it silently falls back to one `su -c` process per command.
 */
object RootShell {
    @Volatile private var persistent = false
    @Volatile private var timeoutBin = false
    @Volatile private var shuttingDown = false
    @Volatile private var free = Channel<RootSession>(Channel.UNLIMITED)
    private val sessions = CopyOnWriteArrayList<RootSession>()
    private val activeProcs = java.util.concurrent.ConcurrentHashMap.newKeySet<Process>()
    @Volatile private var oneShotSem = Semaphore(3)

    @Volatile var modeDescription = "not started"
        private set

    private fun exec(full: String, waitSec: Long, sink: OutputStream?): ShellResult {
        val proc = try {
            ProcessBuilder("su", "-c", full).start()
        } catch (e: IOException) {
            return ShellResult(-1, 0, "", false, "Cannot execute su: ${e.message}")
        }
        activeProcs.add(proc)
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
        activeProcs.remove(proc)
        tOut.join(3000)
        tErr.join(1000)
        val code = if (finished) proc.exitValue() else -1
        return ShellResult(code, bytes.get(), synchronized(err) { err.toString().trim() }, timedOut = !finished)
    }

    /** (Re)creates the shell pool. Call once at the start of a dump. */
    suspend fun configure(n: Int) = withContext(Dispatchers.IO) {
        killAll()
        shuttingDown = false
        val count = n.coerceIn(1, 6)
        val probe = exec("command -v timeout", 15, null)
        val tb = probe.exitCode == 0 && probe.bytes > 0
        timeoutBin = tb
        val ch = Channel<RootSession>(Channel.UNLIMITED)
        val list = mutableListOf<RootSession>()
        for (i in 0 until count) {
            val s = RootSession(i, tb)
            if (s.start()) {
                list += s
                ch.trySend(s)
            } else {
                s.kill()
                break
            }
        }
        sessions.clear()
        sessions.addAll(list)
        free = ch
        persistent = list.isNotEmpty()
        oneShotSem = Semaphore(count)
        modeDescription = if (persistent) "${list.size} persistent root shell(s)" + (if (tb) ", per-command timeouts" else ", watchdog timeouts only")
        else "one-shot su -c per command (persistent shell unavailable)"
    }

    fun killAll() {
        shuttingDown = true
        sessions.forEach { it.kill() }
        activeProcs.forEach {
            try {
                it.destroyForcibly()
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun revive(old: RootSession) {
        withContext(NonCancellable + Dispatchers.IO) {
            old.kill()
            sessions.remove(old)
            if (shuttingDown) return@withContext
            val ns = RootSession(old.id, timeoutBin)
            if (ns.start()) {
                sessions.add(ns)
                free.trySend(ns)
            } else {
                ns.kill()
                if (sessions.isEmpty()) persistent = false
            }
        }
    }

    private suspend fun oneShot(cmd: String, timeoutSec: Int, sink: OutputStream?): ShellResult =
        oneShotSem.withPermit {
            withContext(Dispatchers.IO) {
                val full = if (timeoutBin) "timeout -k 3 $timeoutSec sh -c ${shq(cmd)}" else cmd
                val r = exec(full, timeoutSec + 10L, sink)
                if (timeoutBin && (r.exitCode == 124 || r.exitCode == 137)) r.copy(timedOut = true) else r
            }
        }

    /** Runs [cmd] as root, streaming stdout into [sink]. */
    suspend fun execute(cmd: String, timeoutSec: Int = 60, sink: OutputStream? = null): ShellResult {
        if (!persistent) return oneShot(cmd, timeoutSec, sink)
        val s = withTimeoutOrNull(90_000) { free.receive() } ?: return oneShot(cmd, timeoutSec, sink)
        try {
            return withContext(Dispatchers.IO) { s.run(cmd, timeoutSec, sink) }
        } finally {
            if (s.broken) revive(s) else free.trySend(s)
        }
    }

    /** Runs [cmd] as root and returns captured stdout (capped at 4 MB). */
    suspend fun text(cmd: String, timeoutSec: Int = 30): Pair<ShellResult, String> {
        val cap = CapStream(4 * 1024 * 1024)
        val r = execute(cmd, timeoutSec, cap)
        return r to cap.buf.toString(Charsets.UTF_8.name()).trim()
    }

    /** Verifies root with a one-shot `su -c id`. May block while the root manager shows its grant prompt. */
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
