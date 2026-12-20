package com.romdev.infodumper.ui

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.romdev.infodumper.data.Prefs
import com.romdev.infodumper.dump.Categories
import com.romdev.infodumper.dump.DumpEngine
import com.romdev.infodumper.dump.DumpEvent
import com.romdev.infodumper.dump.DumpResult
import com.romdev.infodumper.dump.LogLevel
import com.romdev.infodumper.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface RootUi {
    data object Checking : RootUi
    data class Granted(val detail: String) : RootUi
    data class Denied(val detail: String) : RootUi
}

data class LogLine(val text: String, val level: LogLevel)

data class DumpUiState(
    val running: Boolean = false,
    val visible: Boolean = false,
    val step: Int = 0,
    val total: Int = 0,
    val label: String = "",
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

    private val _root = MutableStateFlow<RootUi>(RootUi.Checking)
    val root: StateFlow<RootUi> = _root.asStateFlow()

    private val _dump = MutableStateFlow(DumpUiState())
    val dump: StateFlow<DumpUiState> = _dump.asStateFlow()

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

    fun hideLog() {
        if (!_dump.value.running) _dump.update { it.copy(visible = false) }
    }

    private fun addLog(text: String, level: LogLevel) {
        _dump.update { it.copy(log = (it.log + LogLine(text, level)).takeLast(3000)) }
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
        _dump.value = DumpUiState(
            running = true, visible = true, total = chosen.size,
            log = listOf(LogLine("Starting dump of ${chosen.size} categories (PII ${if (pii) "ON" else "OFF"})", LogLevel.STEP))
        )
        viewModelScope.launch {
            engine.run(chosen, skipped, pii)
                .catch { e ->
                    addLog("Dump crashed: ${e.message}", LogLevel.ERROR)
                    _dump.update { it.copy(running = false) }
                }
                .collect { ev ->
                    when (ev) {
                        is DumpEvent.Log -> addLog(ev.text, ev.level)
                        is DumpEvent.Progress -> _dump.update { it.copy(step = ev.step, total = ev.total, label = ev.label) }
                        is DumpEvent.Done -> _dump.update {
                            it.copy(running = false, result = ev.result, step = it.total)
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
        }
    }
}
