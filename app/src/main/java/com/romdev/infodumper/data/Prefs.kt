package com.romdev.infodumper.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.romdev.infodumper.dump.Categories
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "rom_dumper_prefs")

class Prefs(private val context: Context) {
    private val piiKey = booleanPreferencesKey("pii_enabled")
    private fun catKey(id: String) = booleanPreferencesKey("cat_$id")

    val piiEnabled: Flow<Boolean> = context.dataStore.data.map { it[piiKey] ?: false }

    val selected: Flow<Map<String, Boolean>> = context.dataStore.data.map { p ->
        Categories.all.associate { c -> c.id to (p[catKey(c.id)] ?: !c.pii) }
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
