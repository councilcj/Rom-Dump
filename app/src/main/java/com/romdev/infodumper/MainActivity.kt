package com.romdev.infodumper

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.romdev.infodumper.ui.MainScreen
import com.romdev.infodumper.ui.MainViewModel
import com.romdev.infodumper.ui.theme.ROMInfoDumperTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ROMInfoDumperTheme {
                MainScreen(vm)
            }
        }
    }
}
