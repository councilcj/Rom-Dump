package com.romdev.infodumper.dump

import java.io.File

enum class Section(val title: String, val subtitle: String) {
    BUILD("Build & System", "Software identity, kernel and packages. No personal data."),
    HARDWARE("Hardware", "CPU, memory, storage, battery, display, sensors. No personal data."),
    NETWORK("Network", "Addresses, Wi-Fi, Bluetooth, cellular. Contains PII, locked until you confirm the PII box below."),
    ROOT("Root / System dumps", "Raw dumpsys, logs, settings, SELinux and kernel snapshots."),
    PII("PII sensitive", "Identifiers and personal data. Requires explicit confirmation.")
}

data class DumpCategory(
    val id: String,
    val section: Section,
    val title: String,
    val description: String,
    val reads: String,
    val pii: Boolean = false,
    val piiNote: String? = null,
    val run: suspend DumpContext.() -> Unit
)

enum class LogLevel { INFO, OK, WARN, ERROR, STEP }

data class Failure(val step: String, val reason: String)

data class DumpResult(
    val zipFile: File?,
    val failures: List<Failure>,
    val fileCount: Int,
    val error: String? = null
)

sealed interface DumpEvent {
    data class Log(val text: String, val level: LogLevel = LogLevel.INFO) : DumpEvent
    data class Progress(val step: Int, val total: Int, val label: String) : DumpEvent
    data class Done(val result: DumpResult) : DumpEvent
}
