@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package com.romdev.infodumper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) { content() }
        }
    }
}

@Composable
private fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChipsRow(title: String, desc: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, label ->
                FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(label) })
            }
        }
    }
}

@Composable
private fun SliderRow(
    title: String, desc: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
    label: (Float) -> String, onDone: (Float) -> Unit
) {
    var temp by remember(value) { mutableFloatStateOf(value) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(label(temp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value = temp, onValueChange = { temp = it }, valueRange = range, steps = steps, onValueChangeFinished = { onDone(temp) })
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val info by vm.dumpsInfo.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.scanDumps() }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val scales = listOf(0.5f, 1f, 2f, 3f)
    val levels = listOf(1, 6, 9)

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Settings", style = MaterialTheme.typography.headlineLargeEmphasized) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                scrollBehavior = scroll
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Group("Speed") {
                    SliderRow(
                        "Parallel root shells", "How many commands run at the same time. More is faster; lower it if your device stutters or a ROM's su limits sessions.",
                        s.parallelShells.toFloat(), 1f..4f, 2, { "${it.toInt()}" }
                    ) { v -> vm.updateSettings { it.copy(parallelShells = v.toInt()) } }
                    SliderRow(
                        "Per-service dumpsys timeout", "A single dumpsys service that takes longer than this is cut off (then a fallback is tried).",
                        s.perServiceTimeoutSec.toFloat(), 10f..120f, 10, { "${it.toInt()}s" }
                    ) { v -> vm.updateSettings { it.copy(perServiceTimeoutSec = v.toInt()) } }
                    ChipsRow(
                        "Command timeout scale", "Multiplies every other command's timeout. Use 2x or 3x on slow or heavily loaded devices.",
                        scales.map { "${if (it < 1f) "0.5" else it.toInt().toString()}x" }, scales.indexOf(s.timeoutScale).coerceAtLeast(1)
                    ) { i -> vm.updateSettings { it.copy(timeoutScale = scales[i]) } }
                }
            }
            item {
                Group("Reliability") {
                    SwitchRow(
                        "Fallback commands", "When a command fails or returns nothing, try alternative commands and file locations (other tools, other partitions, find-based lookups).",
                        s.fallbacksEnabled
                    ) { v -> vm.updateSettings { it.copy(fallbacksEnabled = v) } }
                    SwitchRow(
                        "Keep partial ZIP when cancelled", "Cancelling still writes a ZIP with everything collected so far (marked _partial).",
                        s.keepPartialOnCancel
                    ) { v -> vm.updateSettings { it.copy(keepPartialOnCancel = v) } }
                    SwitchRow(
                        "Keep screen on while dumping", "Stops the display from sleeping during a dump.",
                        s.keepScreenOn
                    ) { v -> vm.updateSettings { it.copy(keepScreenOn = v) } }
                }
            }
            item {
                Group("Output") {
                    ChipsRow(
                        "ZIP compression", "Fast makes the ZIP sooner but larger; Max is smallest.",
                        listOf("Fast", "Normal", "Max"), levels.indexOf(s.zipLevel).coerceAtLeast(1)
                    ) { i -> vm.updateSettings { it.copy(zipLevel = levels[i]) } }
                    SwitchRow("Open share sheet when finished", "Automatically offers the finished ZIP to share.", s.autoShare) { v -> vm.updateSettings { it.copy(autoShare = v) } }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Saved dumps", style = MaterialTheme.typography.titleMedium)
                        Text(info.ifBlank { "Checking..." }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilledTonalButton(onClick = vm::clearDumps) { Text("Delete all saved dumps") }
                    }
                }
            }
            item {
                Group("Appearance") {
                    ChipsRow(
                        "Theme", "Follow the system or force light/dark.",
                        listOf("System", "Light", "Dark"), s.themeMode.coerceIn(0, 2)
                    ) { i -> vm.updateSettings { it.copy(themeMode = i) } }
                    SwitchRow("Dynamic color (Material You)", "Use your wallpaper colors on Android 12+. Off uses the built-in palette.", s.dynamicColor) { v -> vm.updateSettings { it.copy(dynamicColor = v) } }
                }
            }
            item {
                OutlinedButton(onClick = vm::resetSettings, modifier = Modifier.fillMaxWidth()) { Text("Reset all settings to defaults") }
            }
        }
    }
}
