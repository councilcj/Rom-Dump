package com.romdev.infodumper.data

data class AppSettings(
    val parallelShells: Int = 3,
    val timeoutScale: Float = 1f,
    val perServiceTimeoutSec: Int = 30,
    val fallbacksEnabled: Boolean = true,
    val keepPartialOnCancel: Boolean = true,
    val zipLevel: Int = 6,
    val keepScreenOn: Boolean = true,
    val autoShare: Boolean = false,
    val themeMode: Int = 0, // 0 system, 1 light, 2 dark
    val dynamicColor: Boolean = true
)
