package com.nexus.os.agents

import android.content.Context
import androidx.core.content.edit
import com.nexus.os.ai.Purse
import com.nexus.os.core.agents.AgentPower
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pe.nexus.agents.Agents

data class AgentSettings(
    val enabled: Boolean = true, val mode: Agents.Mode = Agents.Mode.ECO, val taskUsd: Double = 0.02, val monthlyUsd: Double = 0.50,
    /** Null = lo decide [power]. */
    val model: String? = null, val active: Long = 0, val power: AgentPower = AgentPower.AUTO,
) {
    fun purse(chosen: String?) = Purse(ROLE, "NEXUS AGENTS", 1_000_000.0, monthlyUsd, chosen, durable = true)
    companion object { const val ROLE = "AGENTES" }
}

class AgentSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("agentes", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<AgentSettings> = state.asStateFlow()
    val value get() = state.value

    private fun load() = AgentSettings().let { d ->
        AgentSettings(prefs.getBoolean("enabled", d.enabled), Agents.Mode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: d.mode, prefs.getString("taskUsd", null)?.toDoubleOrNull() ?: d.taskUsd,
            prefs.getString("monthlyUsd", null)?.toDoubleOrNull() ?: d.monthlyUsd, prefs.getString("model", null), prefs.getLong("active", 0), AgentPower.entries.firstOrNull { it.name == prefs.getString("power", null) } ?: d.power)
    }

    @Synchronized fun update(change: (AgentSettings) -> AgentSettings) {
        val s = change(state.value).let { it.copy(taskUsd = it.taskUsd.coerceIn(0.0, 100.0), monthlyUsd = it.monthlyUsd.coerceIn(0.0, 1_000.0)) }
        prefs.edit { putBoolean("enabled", s.enabled); putString("mode", s.mode.name); putString("taskUsd", s.taskUsd.toString()); putString("monthlyUsd", s.monthlyUsd.toString()); putString("model", s.model); putLong("active", s.active); putString("power", s.power.name) }
        state.value = s
    }
}
