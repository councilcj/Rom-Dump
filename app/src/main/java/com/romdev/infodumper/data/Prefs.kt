package com.romdev.infodumper.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.romdev.infodumper.dump.Categories
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "rom_dumper_prefs")

class Prefs(private val context: Context) {
    private val piiKey = booleanPreferencesKey("pii_enabled")
    private fun catKey(id: String) = booleanPreferencesKey("cat_$id")

    private val kPar = intPreferencesKey("s_parallel")
    private val kTs = floatPreferencesKey("s_timeout_scale")
    private val kSvc = intPreferencesKey("s_service_timeout")
    private val kFb = booleanPreferencesKey("s_fallbacks")
    private val kPartial = booleanPreferencesKey("s_keep_partial")
    private val kZip = intPreferencesKey("s_zip_level")
    private val kScreen = booleanPreferencesKey("s_keep_screen")
    private val kShare = booleanPreferencesKey("s_auto_share")
    private val kTheme = intPreferencesKey("s_theme")
    private val kDyn = booleanPreferencesKey("s_dynamic")
    private val kTotal = longPreferencesKey("last_total_ms")

    val piiEnabled: Flow<Boolean> = context.dataStore.data.map { it[piiKey] ?: false }

    val selected: Flow<Map<String, Boolean>> = context.dataStore.data.map { p ->
        Categories.all.associate { c -> c.id to (p[catKey(c.id)] ?: !c.pii) }
    }

    private fun read(p: Preferences) = AppSettings(
        parallelShells = p[kPar] ?: 3,
        timeoutScale = p[kTs] ?: 1f,
        perServiceTimeoutSec = p[kSvc] ?: 30,
        fallbacksEnabled = p[kFb] ?: true,
        keepPartialOnCancel = p[kPartial] ?: true,
        zipLevel = p[kZip] ?: 6,
        keepScreenOn = p[kScreen] ?: true,
        autoShare = p[kShare] ?: false,
        themeMode = p[kTheme] ?: 0,
        dynamicColor = p[kDyn] ?: true
    )

    private fun write(p: MutablePreferences, s: AppSettings) {
        p[kPar] = s.parallelShells
        p[kTs] = s.timeoutScale
        p[kSvc] = s.perServiceTimeoutSec
        p[kFb] = s.fallbacksEnabled
        p[kPartial] = s.keepPartialOnCancel
        p[kZip] = s.zipLevel
        p[kScreen] = s.keepScreenOn
        p[kShare] = s.autoShare
        p[kTheme] = s.themeMode
        p[kDyn] = s.dynamicColor
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { read(it) }

    suspend fun updateSettings(t: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p -> write(p, t(read(p))) }
    }

    suspend fun resetSettings() {
        context.dataStore.edit { p -> write(p, AppSettings()) }
    }

    /** Per-category wall time of the last completed run (ms) and the last total wall time, used for ETA. */
    val history: Flow<Pair<Map<String, Long>, Long>> = context.dataStore.data.map { p ->
        val m = Categories.all.mapNotNull { c -> p[longPreferencesKey("dur_${c.id}")]?.let { c.id to it } }.toMap()
        m to (p[kTotal] ?: 0L)
    }

    suspend fun saveHistory(durations: Map<String, Long>, totalMs: Long) {
        context.dataStore.edit { p ->
            durations.forEach { (id, ms) -> p[longPreferencesKey("dur_$id")] = ms }
            p[kTotal] = totalMs
        }
    }

    suspend fun setSelected(id: String, value: Boolean) {
        context.dataStore.edit { it[catKey(id)] = value }
    }

    suspend fun setMany(values: Map<String, Boolean>) {
        context.dataStore.edit { p -> values.forEach { (id, v) -> p[catKey(id)] = v } }
    }

    /** Enabling selects every PII category (the user typed the phrase); disabling clears them. */
    suspend fun setPii(enabled: Boolean) {
        context.dataStore.edit { p ->
            p[piiKey] = enabled
            Categories.all.filter { it.pii }.forEach { p[catKey(it.id)] = enabled }
        }
    }
}
