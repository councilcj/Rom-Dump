package com.romdev.infodumper.dump

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import com.romdev.infodumper.data.AppSettings
import com.romdev.infodumper.root.RootShell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private val DEFAULT_WEIGHTS = mapOf(
    "dumpsys_all" to 90f, "logcat" to 20f, "dropbox" to 20f, "gpu" to 18f, "dumpsys_critical" to 12f,
    "packages" to 10f, "camera" to 8f, "display" to 8f, "wifi" to 8f, "hal_input" to 8f,
    "proc_snapshot" to 8f, "system_state" to 8f, "bluetooth" to 6f, "sensors" to 6f, "cellular" to 6f
)

class DumpEngine(private val app: Context) {
    @Volatile private var workJob: Job? = null

    @Volatile var cancelRequested = false
        private set

    /** Stops the dump: kills running root commands and lets the engine finish with a partial ZIP (if enabled). */
    fun cancel() {
        cancelRequested = true
        RootShell.killAll()
        workJob?.cancel()
    }

    private fun clean(s: String, max: Int) = s.replace(Regex("[^A-Za-z0-9._-]"), "_").take(max)

    fun run(
        selected: List<DumpCategory>,
        skipped: List<Pair<DumpCategory, String>>,
        pii: Boolean,
        settings: AppSettings,
        history: Map<String, Long>,
        lastTotalMs: Long
    ): Flow<DumpEvent> = channelFlow {
        cancelRequested = false
        val t0 = SystemClock.elapsedRealtime()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val staging = File(app.cacheDir, "dump_$stamp").apply { deleteRecursively(); mkdirs() }
        val shared = DumpShared(app, staging, pii, settings) { trySend(it) }
        val total = selected.size

        trySend(DumpEvent.Log("Opening root shells...", LogLevel.STEP))
        RootShell.configure(settings.parallelShells)
        trySend(DumpEvent.Log("Root mode: ${RootShell.modeDescription}; fallbacks ${if (settings.fallbacksEnabled) "ON" else "OFF"}", LogLevel.INFO))

        val weights = selected.associate { c ->
            c.id to ((history[c.id]?.div(1000f)) ?: DEFAULT_WEIGHTS[c.id] ?: 4f).coerceAtLeast(0.5f)
        }
        val totalW = weights.values.sum().coerceAtLeast(1f)
        val progress = ConcurrentHashMap<String, Float>()
        val running = ConcurrentHashMap.newKeySet<String>()
        val durations = ConcurrentHashMap<String, Long>()
        val ctxs = ConcurrentHashMap<String, DumpContext>()
        val finished = ConcurrentHashMap.newKeySet<String>()
        val completed = AtomicInteger()
        val startedCount = AtomicInteger()

        fun emitProgress() {
            val elapsed = (SystemClock.elapsedRealtime() - t0) / 1000f
            val doneW = selected.sumOf { ((progress[it.id] ?: 0f) * (weights[it.id] ?: 0f)).toDouble() }.toFloat()
            val frac = (doneW / totalW).coerceIn(0f, 1f)
            val eta = when {
                frac >= 0.999f -> 0
                frac >= 0.04f -> (elapsed * (1 - frac) / frac).toInt()
                lastTotalMs > 0 -> (lastTotalMs / 1000f - elapsed).coerceAtLeast(1f).toInt()
                else -> -1
            }
            trySend(DumpEvent.Progress(completed.get(), total, frac, eta, elapsed.toInt(), running.toList().sorted()))
        }

        val work = launch {
            val sem = Semaphore(settings.parallelShells + 1)
            val ordered = selected.sortedByDescending { weights[it.id] ?: 0f }
            val jobs = ordered.map { cat ->
                launch {
                    sem.withPermit {
                        val n = startedCount.incrementAndGet()
                        val ctx = DumpContext(shared, cat.title) { f -> progress[cat.id] = f.coerceIn(0f, 1f); }
                        ctxs[cat.id] = ctx
                        running += cat.title
                        ctx.log("[$n/$total] ${cat.title}...", LogLevel.STEP)
                        val ts = SystemClock.elapsedRealtime()
                        try {
                            cat.run(ctx)
                            durations[cat.id] = SystemClock.elapsedRealtime() - ts
                            progress[cat.id] = 1f
                            finished += cat.id
                            val nf = ctx.myFailureCount
                            ctx.log("[$n/$total] ${cat.title}: ${if (nf == 0) "done" else "finished with $nf problem(s)"}", if (nf == 0) LogLevel.OK else LogLevel.WARN)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            ctx.fail(cat.title, "unexpected error: ${t.javaClass.simpleName}: ${t.message}")
                            durations[cat.id] = SystemClock.elapsedRealtime() - ts
                            progress[cat.id] = 1f
                            finished += cat.id
                        } finally {
                            running -= cat.title
                            completed.set(finished.size)
                            emitProgress()
                        }
                    }
                }
            }
            jobs.joinAll()
        }
        workJob = work
        val ticker = launch {
            while (isActive) {
                emitProgress()
                delay(1000)
            }
        }
        work.join()
        ticker.cancel()
        val wasCancelled = cancelRequested
        RootShell.killAll()

        withContext(NonCancellable) {
            val elapsedMs = SystemClock.elapsedRealtime() - t0
            val statuses = selected.map { c ->
                val ctx = ctxs[c.id]
                val st = when {
                    c.id in finished -> if ((ctx?.myFailureCount ?: 0) == 0) "OK" else "PARTIAL (${ctx?.myFailureCount} problem(s))"
                    ctx != null -> "CANCELLED (partial)"
                    else -> "NOT RUN (cancelled)"
                }
                Triple(c, st, ctx?.myFiles?.toList() ?: emptyList())
            }
            if (wasCancelled) trySend(DumpEvent.Log("Cancelled by user.", LogLevel.WARN))
            if (wasCancelled && !settings.keepPartialOnCancel) {
                staging.deleteRecursively()
                trySend(DumpEvent.Done(DumpResult(null, shared.failures.toList(), 0, null, true, shared.fallbackNotes.size, elapsedMs)))
            } else {
                trySend(DumpEvent.Log("Writing 99_failures.txt and 00_INDEX.txt...", LogLevel.STEP))
                val fl = shared.failures.toList()
                File(staging, "99_failures.txt").writeText(buildFailures(fl))
                File(staging, "00_INDEX.txt").writeText(buildIndex(shared, pii, statuses, skipped, staging, settings, wasCancelled, elapsedMs, durations))
                val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "ROMInfoDump")
                val name = "ROMInfoDump_${clean(Build.DEVICE, 24)}_${clean(Build.ID + "_" + Build.VERSION.INCREMENTAL, 40)}_$stamp${if (wasCancelled) "_partial" else ""}.zip"
                val out = File(dir, name)
                try {
                    trySend(DumpEvent.Log("Creating ZIP...", LogLevel.STEP))
                    val count = ZipExporter.export(staging, out, settings.zipLevel)
                    trySend(DumpEvent.Log("Saved: ${out.absolutePath} (${humanSize(out.length())}, $count files)", LogLevel.OK))
                    trySend(DumpEvent.Done(DumpResult(out, fl, count, null, wasCancelled, shared.fallbackNotes.size, elapsedMs, durations.toMap())))
                } catch (t: Throwable) {
                    trySend(DumpEvent.Log("ZIP export failed: ${t.message}", LogLevel.ERROR))
                    trySend(DumpEvent.Done(DumpResult(null, fl, 0, t.message ?: "export failed", wasCancelled, shared.fallbackNotes.size, elapsedMs)))
                } finally {
                    staging.deleteRecursively()
                }
            }
        }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    private fun buildFailures(f: List<Failure>): String = buildString {
        appendLine("ROM Info Dumper - failures")
        appendLine("=".repeat(40))
        if (f.isEmpty()) appendLine("No failures recorded.")
        f.forEachIndexed { i, x -> appendLine("${i + 1}. ${x.step}\n     ${x.reason}") }
    }

    private fun fmt(ms: Long): String = "%d:%02d".format(ms / 60000, (ms / 1000) % 60)

    private fun buildIndex(
        shared: DumpShared,
        pii: Boolean,
        statuses: List<Triple<DumpCategory, String, List<String>>>,
        skipped: List<Pair<DumpCategory, String>>,
        staging: File,
        settings: AppSettings,
        cancelled: Boolean,
        elapsedMs: Long,
        durations: Map<String, Long>
    ): String = buildString {
        val pkg = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        appendLine("ROM INFO DUMPER - DUMP INDEX")
        appendLine("=".repeat(60))
        appendLine("Generated      : ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
        appendLine("App            : ROM Info Dumper v$pkg (${app.packageName})")
        appendLine("Status         : ${if (cancelled) "CANCELLED by user - partial dump" else "complete"}")
        appendLine("Duration       : ${fmt(elapsedMs)} (root: ${RootShell.modeDescription})")
        appendLine("PII included   : ${if (pii) "YES (user typed the confirmation phrase)" else "NO"}")
        appendLine("Fallbacks      : ${if (settings.fallbacksEnabled) "enabled" else "disabled"}, ${shared.fallbackNotes.size} used")
        appendLine("Data transfer  : none. Everything was written locally; the app has no INTERNET permission.")
        appendLine()
        appendLine("DEVICE SUMMARY")
        appendLine("-".repeat(60))
        appendLine("Manufacturer   : ${Build.MANUFACTURER}")
        appendLine("Brand          : ${Build.BRAND}")
        appendLine("Model          : ${Build.MODEL}")
        appendLine("Device         : ${Build.DEVICE}")
        appendLine("Product        : ${Build.PRODUCT}")
        appendLine("Fingerprint    : ${Build.FINGERPRINT}")
        appendLine("Android        : ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Security patch : ${Build.VERSION.SECURITY_PATCH}")
        appendLine("Kernel         : ${System.getProperty("os.version")}")
        appendLine()
        appendLine("CATEGORIES COLLECTED")
        appendLine("-".repeat(60))
        if (statuses.isEmpty()) appendLine("(none)")
        for ((c, st, files) in statuses) {
            val d = durations[c.id]?.let { "  [${fmt(it)}]" } ?: ""
            appendLine("[$st] ${c.title}${if (c.pii) "  [PII]" else ""}$d")
            files.sorted().forEach { appendLine("      $it") }
        }
        appendLine()
        appendLine("CATEGORIES SKIPPED")
        appendLine("-".repeat(60))
        if (skipped.isEmpty()) appendLine("(none)")
        skipped.forEach { (c, why) -> appendLine("[SKIPPED: $why] ${c.title}${if (c.pii) "  [PII]" else ""}") }
        appendLine()
        appendLine("FALLBACK COMMANDS USED: ${shared.fallbackNotes.size}")
        shared.fallbackNotes.forEach { appendLine("  - $it") }
        appendLine()
        appendLine("FAILURES: ${shared.failures.size} (details in 99_failures.txt)")
        shared.failures.toList().forEach { appendLine("  - ${it.step}: ${it.reason}") }
        appendLine()
        appendLine("FILES")
        appendLine("-".repeat(60))
        shared.written.toList().sorted().forEach { appendLine(String.format("%10s  %s", humanSize(File(staging, it).length()), it)) }
        appendLine("00_INDEX.txt, 99_failures.txt")
    }
}
