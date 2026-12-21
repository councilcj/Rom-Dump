package com.romdev.infodumper.ui

import android.app.Application
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.romdev.infodumper.data.AppSettings
import com.romdev.infodumper.data.Prefs
import com.romdev.infodumper.dump.Categories
import com.romdev.infodumper.dump.DumpEngine
import com.romdev.infodumper.dump.DumpEvent
import com.romdev.infodumper.dump.DumpResult
import com.romdev.infodumper.dump.LogLevel
import com.romdev.infodumper.dump.humanSize
import com.romdev.infodumper.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface RootUi {
    data object Checking : RootUi
    data class Granted(val detail: String) : RootUi
    data class Denied(val detail: String) : RootUi
}

data class LogLine(val text: String, val level: LogLevel)

data class DumpUiState(
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val visible: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val fraction: Float = 0f,
    val etaSec: Int = -1,
    val elapsedSec: Int = 0,
    val running_labels: List<String> = emptyList(),
    val log: List<LogLine> = emptyList(),
    val result: DumpResult? = null
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val engine = DumpEngine(app)

    val selected: StateFlow<Map<String, Boolean>> = prefs.selected.stateIn(
        viewModelScope, SharingStarted.Eagerly, Categories.all.associate { it.id to false }
    )
    val piiEnabled: StateFlow<Boolean> = prefs.piiEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val settings: StateFlow<AppSettings> = prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _root = MutableStateFlow<RootUi>(RootUi.Checking)
    val root: StateFlow<RootUi> = _root.asStateFlow()

    private val _dump = MutableStateFlow(DumpUiState())
    val dump: StateFlow<DumpUiState> = _dump.asStateFlow()

    private val _dumpsInfo = MutableStateFlow("")
    val dumpsInfo: StateFlow<String> = _dumpsInfo.asStateFlow()

    /** Set when a finished dump should open the share sheet (setting "auto share"). Consumed by the UI. */
    private val _shareRequest = MutableStateFlow<File?>(null)
    val shareRequest: StateFlow<File?> = _shareRequest.asStateFlow()
    fun shareConsumed() {
        _shareRequest.value = null
    }

    private val logBuffer = ArrayList<LogLine>()
    private var lastFlush = 0L

    init {
        checkRoot()
    }

    fun checkRoot() {
        _root.value = RootUi.Checking
        viewModelScope.launch {
            val s = RootShell.checkRoot()
            _root.value = if (s.granted) RootUi.Granted(s.detail) else RootUi.Denied(s.detail)
        }
    }

    fun toggle(id: String) {
        viewModelScope.launch { prefs.setSelected(id, !(selected.value[id] ?: false)) }
    }

    fun selectAllNonPii() {
        viewModelScope.launch { prefs.setMany(Categories.all.filter { !it.pii }.associate { it.id to true }) }
    }

    fun clearAll() {
        viewModelScope.launch {
            prefs.setMany(Categories.all.associate { it.id to false })
            prefs.setPii(false)
        }
    }

    fun enablePii() {
        viewModelScope.launch { prefs.setPii(true) }
    }

    fun disablePii() {
        viewModelScope.launch { prefs.setPii(false) }
    }

    fun updateSettings(t: (AppSettings) -> AppSettings) {
        viewModelScope.launch { prefs.updateSettings(t) }
    }

    fun resetSettings() {
        viewModelScope.launch { prefs.resetSettings() }
    }

    fun hideLog() {
        if (!_dump.value.running) _dump.update { it.copy(visible = false) }
    }

    fun cancelDump() {
        if (!_dump.value.running || _dump.value.cancelling) return
        _dump.update { it.copy(cancelling = true) }
        addLog("Cancelling... stopping root commands", LogLevel.WARN)
        flushLog()
        engine.cancel()
    }

    // Log lines arrive in bursts from parallel workers; batch them so the UI isn't re-laid-out for every line.
    private fun addLog(text: String, level: LogLevel) {
        logBuffer.add(LogLine(text, level))
        val now = SystemClock.elapsedRealtime()
        if (now - lastFlush > 200) flushLog()
    }

    private fun flushLog() {
        if (logBuffer.isEmpty()) return
        val add = ArrayList(logBuffer)
        logBuffer.clear()
        lastFlush = SystemClock.elapsedRealtime()
        _dump.update { it.copy(log = (it.log + add).takeLast(3000)) }
    }

    fun startDump() {
        if (_dump.value.running) return
        val pii = piiEnabled.value
        val sel = selected.value
        val chosen = Categories.all.filter { sel[it.id] == true && (!it.pii || pii) }
        val skipped = Categories.all.filter { it !in chosen }.map { c ->
            c to if (c.pii && !pii) "PII not confirmed" else "not selected"
        }
        if (chosen.isEmpty()) {
            Toast.makeText(getApplication(), "Select at least one category first", Toast.LENGTH_SHORT).show()
            return
        }
        logBuffer.clear()
        _dump.value = DumpUiState(
            running = true, visible = true, total = chosen.size,
            log = listOf(LogLine("Starting dump of ${chosen.size} categories (PII ${if (pii) "ON" else "OFF"})", LogLevel.STEP))
        )
        viewModelScope.launch {
            val (history, lastTotal) = prefs.history.first()
            val cfg = settings.value
            engine.run(chosen, skipped, pii, cfg, history, lastTotal)
                .catch { e ->
                    addLog("Dump crashed: ${e.message}", LogLevel.ERROR)
                    flushLog()
                    _dump.update { it.copy(running = false, cancelling = false) }
                }
                .collect { ev ->
                    when (ev) {
                        is DumpEvent.Log -> addLog(ev.text, ev.level)
                        is DumpEvent.Progress -> {
                            flushLog()
                            _dump.update {
                                it.copy(
                                    completed = ev.completed, total = ev.total, fraction = ev.fraction,
                                    etaSec = ev.etaSec, elapsedSec = ev.elapsedSec, running_labels = ev.running
                                )
                            }
                        }
                        is DumpEvent.Done -> {
                            flushLog()
                            _dump.update {
                                it.copy(running = false, cancelling = false, result = ev.result, completed = it.total, fraction = 1f, etaSec = 0, running_labels = emptyList())
                            }
                            if (!ev.result.cancelled && ev.result.durations.isNotEmpty()) prefs.saveHistory(ev.result.durations, ev.result.elapsedMs)
                            if (cfg.autoShare && ev.result.zipFile != null) _shareRequest.value = ev.result.zipFile
                            if (ev.result.fallbacksUsed > 0) addLog("${ev.result.fallbacksUsed} command(s) needed a fallback (listed in 00_INDEX.txt)", LogLevel.INFO)
                            flushLog()
                        }
                    }
                }
        }
    }

    fun saveCopy(uri: Uri) {
        val f = _dump.value.result?.zipFile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    f.inputStream().use { it.copyTo(out) }
                }
                addLog("Saved a copy through the file picker", LogLevel.OK)
            } catch (t: Throwable) {
                addLog("Save failed: ${t.message}", LogLevel.ERROR)
            }
            flushLog()
        }
    }

    private fun dumpDir() = File(getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "ROMInfoDump")

    fun scanDumps() {
        viewModelScope.launch(Dispatchers.IO) {
            val files = dumpDir().listFiles { f -> f.isFile && f.name.endsWith(".zip") }.orEmpty()
            _dumpsInfo.value = if (files.isEmpty()) "No saved dumps" else "${files.size} saved dump(s), ${humanSize(files.sumOf { it.length() })}"
        }
    }

    fun clearDumps() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                dumpDir().listFiles { f -> f.isFile && (f.name.endsWith(".zip") || f.name.endsWith(".part")) }.orEmpty().forEach { it.delete() }
            }
            scanDumps()
        }
    }
}
