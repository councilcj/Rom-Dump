package com.romdev.infodumper

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.romdev.infodumper.ui.MainScreen
import com.romdev.infodumper.ui.MainViewModel
import com.romdev.infodumper.ui.SettingsScreen
import com.romdev.infodumper.ui.theme.ROMInfoDumperTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            var showSettings by rememberSaveable { mutableStateOf(false) }
            ROMInfoDumperTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                if (showSettings) {
                    BackHandler { showSettings = false }
                    SettingsScreen(vm, onBack = { showSettings = false })
                } else {
                    MainScreen(vm, onOpenSettings = { showSettings = true })
                }
            }
        }
    }
}
