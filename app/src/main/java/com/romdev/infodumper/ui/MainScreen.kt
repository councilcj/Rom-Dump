@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package com.romdev.infodumper.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.romdev.infodumper.dump.Categories
import com.romdev.infodumper.dump.Section
import kotlinx.coroutines.launch

private fun fmtTime(sec: Int): String = "%d:%02d".format(sec / 60, sec % 60)

private fun piiPermissions(): List<String> = buildList {
    add(Manifest.permission.READ_PHONE_STATE)
    add(Manifest.permission.READ_PHONE_NUMBERS)
    add(Manifest.permission.GET_ACCOUNTS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
}

@Composable
fun MainScreen(vm: MainViewModel, onOpenSettings: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val piiEnabled by vm.piiEnabled.collectAsStateWithLifecycle()
    val root by vm.root.collectAsStateWithLifecycle()
    val dump by vm.dump.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val shareReq by vm.shareRequest.collectAsStateWithLifecycle()

    var showPiiDialog by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var showRootDialog by remember { mutableStateOf(false) }
    var showRationale by remember { mutableStateOf(false) }

    SideEffect { view.keepScreenOn = dump.running && settings.keepScreenOn }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.startDump() }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.saveCopy(uri)
    }

    val listState = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val enabledCount = Categories.all.count { selected[it.id] == true && (!it.pii || piiEnabled) }

    fun missingPerms() = piiPermissions().filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

    fun onDump() {
        when {
            root !is RootUi.Granted -> {
                vm.checkRoot(); showRootDialog = true
            }
            piiEnabled && missingPerms().isNotEmpty() -> showRationale = true
            else -> vm.startDump()
        }
    }

    fun shareFile(f: java.io.File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Share ROM info dump").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun share() {
        dump.result?.zipFile?.let { shareFile(it) }
    }

    LaunchedEffect(shareReq) {
        shareReq?.let { shareFile(it); vm.shareConsumed() }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("ROM Info Dumper", style = MaterialTheme.typography.headlineLargeEmphasized) },
                actions = {
                    IconButton(onClick = { showInfo = true }) { Icon(Icons.Rounded.Info, "What this app collects") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Rounded.Settings, "Settings") }
                },
                scrollBehavior = scroll
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                tonalElevation = 3.dp
            ) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AnimatedVisibility(dump.visible) {
                        LogPanel(dump, onShare = ::share, onSave = {
                            dump.result?.zipFile?.let { saveLauncher.launch(it.name) }
                        }, onHide = vm::hideLog)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (dump.running) {
                            Button(
                                onClick = vm::cancelDump,
                                enabled = !dump.cancelling,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                                shape = RoundedCornerShape(24.dp),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)
                            ) {
                                Icon(Icons.Rounded.Close, null)
                                Spacer(Modifier.width(8.dp))
                                Text(if (dump.cancelling) "Stopping..." else "Cancel", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Button(
                                onClick = ::onDump,
                                shape = RoundedCornerShape(24.dp),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null)
                                Spacer(Modifier.width(8.dp))
                                Text("Dump", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (dump.running) {
                                val eta = if (dump.etaSec < 0) "estimating..." else "~${fmtTime(dump.etaSec)} left"
                                Text(
                                    "${dump.completed}/${dump.total} done  |  ${fmtTime(dump.elapsedSec)} elapsed  |  $eta",
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1
                                )
                                LinearWavyProgressIndicator(progress = { dump.fraction }, modifier = Modifier.fillMaxWidth())
                                if (dump.running_labels.isNotEmpty()) {
                                    Text(
                                        "Now: ${dump.running_labels.take(3).joinToString(", ")}",
                                        style = MaterialTheme.typography.labelSmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                Text("$enabledCount categories selected", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    if (piiEnabled) "PII is ON" else "PII is OFF",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (piiEnabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "root") { RootCard(root, vm::checkRoot) }
            item(key = "offline") { OfflineChip() }
            item(key = "quick") { QuickActions(vm::selectAllNonPii, vm::clearAll) }
            for (section in listOf(Section.BUILD, Section.HARDWARE, Section.NETWORK, Section.ROOT)) {
                item(key = "h_${section.name}") { SectionHeader(section) }
                items(Categories.bySection(section), key = { it.id }) { c ->
                    CategoryCard(
                        cat = c,
                        checked = selected[c.id] == true,
                        locked = c.pii && !piiEnabled,
                        onToggle = { vm.toggle(c.id) },
                        onLockedClick = { scope.launch { listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - 1) } }
                    )
                }
            }
            item(key = "pii") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Section.PII)
                    PiiCard(
                        enabled = piiEnabled,
                        selected = selected,
                        onMasterClick = { if (piiEnabled) vm.disablePii() else showPiiDialog = true },
                        onToggle = vm::toggle
                    )
                }
            }
        }
    }

    if (showPiiDialog) {
        PiiDialog(
            onOk = { showPiiDialog = false; vm.enablePii() },
            onCancel = { showPiiDialog = false }
        )
    }
    if (showRootDialog) RootRequiredDialog(root, onRetry = vm::checkRoot, onClose = { showRootDialog = false })
    if (showRationale) {
        PermissionRationaleDialog(
            onContinue = { showRationale = false; permLauncher.launch(missingPerms().toTypedArray()) },
            onCancel = { showRationale = false }
        )
    }
    if (showInfo) InfoSheet(onClose = { showInfo = false })
}

@Composable
fun InfoSheet(onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { Text("What this app collects", style = MaterialTheme.typography.headlineMediumEmphasized) }
            item {
                Text(
                    "ROM Info Dumper uses root to read system and hardware information and packs it into one ZIP in this app's Documents folder. " +
                        "Nothing is ever sent anywhere: the app does not hold the INTERNET permission. You choose every category, and each one lists the exact data it reads.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            item { Text("Not personal data", style = MaterialTheme.typography.titleLargeEmphasized) }
            items(Categories.all.filter { !it.pii }, key = { "i_${it.id}" }) { c ->
                Column {
                    Text(c.title, fontWeight = FontWeight.SemiBold)
                    Text(c.reads, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { Text("PII (needs the typed confirmation phrase)", style = MaterialTheme.typography.titleLargeEmphasized, color = MaterialTheme.colorScheme.error) }
            items(Categories.all.filter { it.pii }, key = { "p_${it.id}" }) { c ->
                Column {
                    Text(c.title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                    Text(c.reads, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { Text("Never read", style = MaterialTheme.typography.titleLargeEmphasized) }
            item {
                Text(
                    "Wi-Fi passwords, Bluetooth pairing keys, VPN credentials, message/contact contents, app data or the contents of any private app directory. Only counts and directory names where stated.",
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Default
                )
            }
        }
    }
}
