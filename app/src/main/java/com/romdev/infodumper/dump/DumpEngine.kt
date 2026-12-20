package com.romdev.infodumper.dump

import android.content.Context
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DumpEngine(private val app: Context) {

    private fun clean(s: String, max: Int) = s.replace(Regex("[^A-Za-z0-9._-]"), "_").take(max)

    fun run(
        selected: List<DumpCategory>,
        skipped: List<Pair<DumpCategory, String>>,
        pii: Boolean
    ): Flow<DumpEvent> = channelFlow {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val staging = File(app.cacheDir, "dump_$stamp").apply { deleteRecursively(); mkdirs() }
        val ctx = DumpContext(app, staging, pii) { trySend(it) }
        val statuses = mutableListOf<Triple<DumpCategory, String, List<String>>>()
        val total = selected.size

        selected.forEachIndexed { i, cat ->
            ctx.currentStep = cat.title
            trySend(DumpEvent.Progress(i + 1, total, cat.title))
            ctx.log("[${i + 1}/$total] ${cat.title}...", LogLevel.STEP)
            val beforeFiles = ctx.writtenFiles.toSet()
            val beforeFail = ctx.failures.size
            try {
                cat.run(ctx)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ctx.fail(cat.title, "unexpected error: ${t.javaClass.simpleName}: ${t.message}")
            }
            val newFails = ctx.failures.size - beforeFail
            val status = if (newFails == 0) "OK" else "PARTIAL ($newFails problem(s))"
            ctx.log("[${i + 1}/$total] ${cat.title}: ${if (newFails == 0) "done" else "finished with $newFails problem(s)"}", if (newFails == 0) LogLevel.OK else LogLevel.WARN)
            statuses += Triple(cat, status, (ctx.writtenFiles - beforeFiles).toList())
        }

        ctx.currentStep = "export"
        ctx.log("Writing 99_failures.txt and 00_INDEX.txt...", LogLevel.STEP)
        ctx.writeText("99_failures.txt", buildFailures(ctx.failures))
        ctx.writeText("00_INDEX.txt", buildIndex(ctx, pii, statuses, skipped, staging))

        val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "ROMInfoDump")
        val name = "ROMInfoDump_${clean(Build.DEVICE, 24)}_${clean(Build.ID + "_" + Build.VERSION.INCREMENTAL, 40)}_$stamp.zip"
        val out = File(dir, name)
        try {
            ctx.log("Creating ZIP...", LogLevel.STEP)
            val count = ZipExporter.export(staging, out)
            ctx.log("Saved: ${out.absolutePath} (${humanSize(out.length())}, $count files)", LogLevel.OK)
            trySend(DumpEvent.Done(DumpResult(out, ctx.failures.toList(), count)))
        } catch (t: Throwable) {
            ctx.log("ZIP export failed: ${t.message}", LogLevel.ERROR)
            trySend(DumpEvent.Done(DumpResult(null, ctx.failures.toList(), 0, t.message ?: "export failed")))
        } finally {
            staging.deleteRecursively()
        }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    private fun buildFailures(f: List<Failure>): String = buildString {
        appendLine("ROM Info Dumper - failures")
        appendLine("=".repeat(40))
        if (f.isEmpty()) appendLine("No failures recorded.")
        f.forEachIndexed { i, x -> appendLine("${i + 1}. ${x.step}\n     ${x.reason}") }
    }

    private fun buildIndex(
        ctx: DumpContext,
        pii: Boolean,
        statuses: List<Triple<DumpCategory, String, List<String>>>,
        skipped: List<Pair<DumpCategory, String>>,
        staging: File
    ): String = buildString {
        val pkg = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        appendLine("ROM INFO DUMPER - DUMP INDEX")
        appendLine("=".repeat(60))
        appendLine("Generated      : ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
        appendLine("App            : ROM Info Dumper v$pkg (${app.packageName})")
        appendLine("PII included   : ${if (pii) "YES (user typed the confirmation phrase)" else "NO"}")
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
            appendLine("[$st] ${c.title}${if (c.pii) "  [PII]" else ""}")
            files.sorted().forEach { appendLine("      $it") }
        }
        appendLine()
        appendLine("CATEGORIES SKIPPED")
        appendLine("-".repeat(60))
        if (skipped.isEmpty()) appendLine("(none)")
        skipped.forEach { (c, why) -> appendLine("[SKIPPED: $why] ${c.title}${if (c.pii) "  [PII]" else ""}") }
        appendLine()
        appendLine("FAILURES: ${ctx.failures.size} (details in 99_failures.txt)")
        ctx.failures.forEach { appendLine("  - ${it.step}: ${it.reason}") }
        appendLine()
        appendLine("FILES")
        appendLine("-".repeat(60))
        val all = ctx.writtenFiles.sorted()
        all.forEach { appendLine(String.format("%10s  %s", humanSize(File(staging, it).length()), it)) }
        appendLine("00_INDEX.txt, 99_failures.txt")
    }
}
