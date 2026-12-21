@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package com.romdev.infodumper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.romdev.infodumper.dump.Categories
import com.romdev.infodumper.dump.DumpCategory
import com.romdev.infodumper.dump.LogLevel
import com.romdev.infodumper.dump.Section

const val PII_PHRASE = "I KNOW THIS INFORMATION IS PRIVATE AND PERSONAL, EXPOSE AND DUMP ANYWAYS"

@Composable
fun PiiBadge() {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Warning, null, Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text("PII", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun InfoExposed(reads: String) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("INFO EXPOSED", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(reads, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun PiiWarning(note: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Rounded.Warning, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun SectionHeader(section: Section) {
    Column(Modifier.padding(top = 12.dp, bottom = 2.dp, start = 4.dp)) {
        Text(section.title, style = MaterialTheme.typography.headlineSmallEmphasized)
        Text(section.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CategoryCard(cat: DumpCategory, checked: Boolean, locked: Boolean, onToggle: () -> Unit, onLockedClick: () -> Unit) {
    val container = if (cat.pii) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
    else MaterialTheme.colorScheme.surfaceContainerHigh
    Card(
        onClick = if (locked) onLockedClick else onToggle,
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier.fillMaxWidth().alpha(if (locked) 0.65f else 1f)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Checkbox(checked = checked && !locked, onCheckedChange = null, enabled = !locked)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(cat.title, style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.weight(1f, fill = false))
                        if (cat.pii) PiiBadge()
                    }
                    Text(cat.description, style = MaterialTheme.typography.bodyMedium)
                }
            }
            InfoExposed(cat.reads)
            cat.piiNote?.let { PiiWarning(it) }
            if (locked) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp))
                    Text("Locked. Tap to jump to the PII box below and confirm.", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
fun RootCard(state: RootUi, onRetry: () -> Unit) {
    when (state) {
        RootUi.Checking -> Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LoadingIndicator(Modifier.size(44.dp))
                Column {
                    Text("Checking root access...", style = MaterialTheme.typography.titleMedium)
                    Text("Approve the prompt from your root manager.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        is RootUi.Granted -> Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Root access granted", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(state.detail, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
        is RootUi.Denied -> Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Warning, null)
                    Text("ROOT REQUIRED", style = MaterialTheme.typography.titleLargeEmphasized, fontWeight = FontWeight.Bold)
                }
                Text("This app only works with root. Dumping is blocked until root access is granted.")
                Text(state.detail, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Button(onClick = onRetry) { Text("Check root again") }
            }
        }
    }
}

@Composable
fun OfflineChip() {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.CloudOff, null, Modifier.size(18.dp))
            Text("Offline only. No network, no INTERNET permission. Data stays on this device.", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun QuickActions(onSelectAll: () -> Unit, onClear: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = onSelectAll) { Text("Select all (non-PII)") }
        OutlinedButton(onClick = onClear) { Text("Clear all") }
    }
}

@Composable
fun PiiCard(enabled: Boolean, selected: Map<String, Boolean>, onMasterClick: () -> Unit, onToggle: (String) -> Unit) {
    val piiCats = Categories.bySection(Section.PII)
    Card(
        onClick = onMasterClick,
        shape = RoundedCornerShape(32.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = enabled, onCheckedChange = null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("PII: personal & identifying data", style = MaterialTheme.typography.titleLargeEmphasized)
                    Text(if (enabled) "ENABLED. PII will be included in the dump. Tap to turn off." else "Disabled. Tap to enable (you must type a confirmation phrase).", style = MaterialTheme.typography.bodyMedium)
                }
                PiiBadge()
            }
            Text(
                "Why the confirmation exists: these items identify you and your device (IMEI, serial, SIM, MAC addresses, accounts, network addresses, location state). A ZIP containing them must never be posted publicly. Turning PII off needs no phrase; turning it on again does.",
                style = MaterialTheme.typography.bodySmall
            )
            piiCats.forEach { c ->
                Surface(
                    onClick = { if (enabled) onToggle(c.id) },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top) {
                        Checkbox(checked = enabled && selected[c.id] == true, onCheckedChange = null, enabled = enabled)
                        Spacer(Modifier.width(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(c.title, style = MaterialTheme.typography.titleMedium)
                            Text(c.description, style = MaterialTheme.typography.bodySmall)
                            InfoExposed(c.reads)
                            c.piiNote?.let { PiiWarning(it) }
                        }
                    }
                }
            }
            Text("The Network categories above are also PII and unlock together with this box.", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun PiiDialog(onOk: () -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val matches = text.trim() == PII_PHRASE
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Confirm PII exposure", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Type this phrase exactly to include private data in the dump:", style = MaterialTheme.typography.bodySmall)
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Text(PII_PHRASE, Modifier.padding(10.dp), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 2,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    isError = text.isNotEmpty() && !matches,
                    supportingText = { if (text.isNotEmpty() && !matches) Text("Does not match yet (case-sensitive)") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = onOk, enabled = matches) { Text("OK") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
fun LogPanel(state: DumpUiState, onShare: () -> Unit, onSave: () -> Unit, onHide: () -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.log.size) {
        if (state.log.isNotEmpty()) listState.scrollToItem(state.log.lastIndex)
    }
    Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().height(220.dp)) {
                items(state.log) { l ->
                    val color = when (l.level) {
                        LogLevel.STEP -> MaterialTheme.colorScheme.primary
                        LogLevel.OK -> MaterialTheme.colorScheme.tertiary
                        LogLevel.WARN -> MaterialTheme.colorScheme.secondary
                        LogLevel.ERROR -> MaterialTheme.colorScheme.error
                        LogLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(l.text, color = color, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = if (l.level == LogLevel.STEP) FontWeight.Bold else FontWeight.Normal)
                }
            }
            val r = state.result
            if (r != null) {
                if (r.zipFile != null) {
                    Text("Saved: ${r.zipFile.absolutePath}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    Text(
                        (if (r.cancelled) "Cancelled (partial). " else "") + "${r.fileCount} files, ${r.failures.size} problem(s) in 99_failures.txt, ${r.fallbacksUsed} fallback(s) used, took ${r.elapsedMs / 60000}:${"%02d".format((r.elapsedMs / 1000) % 60)}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onShare) { Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
                        FilledTonalButton(onClick = onSave) { Icon(Icons.Rounded.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save as...") }
                        TextButton(onClick = onHide) { Text("Hide log") }
                    }
                } else if (r.cancelled) {
                    Text("Cancelled. Nothing was saved (partial ZIPs are turned off in Settings).", style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = onHide) { Text("Hide log") }
                } else {
                    Text("Export failed: ${r.error}", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onHide) { Text("Hide log") }
                }
            }
        }
    }
}

@Composable
fun RootRequiredDialog(state: RootUi, onRetry: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Rounded.Warning, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Root access required") },
        text = {
            Text(
                when (state) {
                    RootUi.Checking -> "Still waiting for the root manager. Approve the prompt, then try again."
                    is RootUi.Granted -> "Root is available."
                    is RootUi.Denied -> "Dumping is blocked because root was not granted.\n\n${state.detail}"
                }
            )
        },
        confirmButton = { TextButton(onClick = { onRetry(); onClose() }) { Text("Check again") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

@Composable
fun PermissionRationaleDialog(onContinue: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Permissions for PII data") },
        text = {
            Text(
                "To read identifiers through Android's own APIs, the app will ask for: Phone (IMEI/SIM state), Phone numbers, Accounts and Bluetooth (paired devices). " +
                    "They are used only to write 07_pii and 03_network files into the local ZIP. Denying them still lets the root-based parts run."
            )
        },
        confirmButton = { TextButton(onClick = onContinue) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
