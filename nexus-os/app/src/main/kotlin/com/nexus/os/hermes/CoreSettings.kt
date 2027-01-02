package com.nexus.os.hermes

import android.content.Context
import androidx.core.content.edit
import com.nexus.os.ai.Purse
import com.nexus.os.core.hermes.AiProvider
import com.nexus.os.core.hermes.Autonomy
import com.nexus.os.core.hermes.CoreChoices
import com.nexus.os.core.hermes.Permit
import com.nexus.os.core.hermes.ToolGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Ajustes del motor. Las claves no están aquí: van cifradas en SecretStore. */
class CoreSettings(context: Context) {
    private val prefs = context.getSharedPreferences("nucleo", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load()); val flow: StateFlow<CoreChoices> = state.asStateFlow(); val value get() = state.value
    private val list = MutableStateFlow(loadProviders()); val providers: StateFlow<List<AiProvider>> = list.asStateFlow()

    private fun load() = CoreChoices().let { d -> CoreChoices(
        Autonomy.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: d.mode,
        ToolGroup.entries.mapNotNull { g -> Permit.entries.firstOrNull { it.name == prefs.getString("p_${g.name}", null) }?.let { g to it } }.toMap(),
        prefs.getString("daily", null)?.toDoubleOrNull() ?: d.dailyUsd, prefs.getString("monthly", null)?.toDoubleOrNull() ?: d.monthlyUsd, prefs.getInt("taskTokens", d.taskTokens), prefs.getInt("turns", d.turns), prefs.getInt("answer", d.answerTokens),
        prefs.getBoolean("memory", d.memory), prefs.getBoolean("learn", d.learn), prefs.getString("provider", null).orEmpty(), prefs.getBoolean("strong", d.strong), prefs.getStringSet("asleep", null)?.toSet().orEmpty(), prefs.getInt("idle", d.idleMinutes)) }

    @Synchronized fun update(change: (CoreChoices) -> CoreChoices) {
        val s = change(state.value).let { it.copy(dailyUsd = it.dailyUsd.coerceIn(0.0, 100.0), monthlyUsd = it.monthlyUsd.coerceIn(0.0, 1_000.0), taskTokens = it.taskTokens.coerceIn(20_000, 2_000_000), turns = it.turns.coerceIn(3, 60), answerTokens = it.answerTokens.coerceIn(500, 16_000)) }
        prefs.edit { putString("mode", s.mode.name); ToolGroup.entries.forEach { g -> s.permits[g].let { if (it == null) remove("p_${g.name}") else putString("p_${g.name}", it.name) } }; putString("daily", s.dailyUsd.toString()); putString("monthly", s.monthlyUsd.toString()); putInt("taskTokens", s.taskTokens); putInt("turns", s.turns); putInt("answer", s.answerTokens)
            putBoolean("memory", s.memory); putBoolean("learn", s.learn); putString("provider", s.provider); putBoolean("strong", s.strong); putStringSet("asleep", s.asleep); putInt("idle", s.idleMinutes) }
        state.value = s
    }

    private fun loadProviders() = prefs.getStringSet("providers", null).orEmpty().mapNotNull { id -> fun s(k: String): String? { return prefs.getString("pr_${id}_$k", null) }; AiProvider(id, s("label") ?: return@mapNotNull null, s("url").orEmpty(), s("model").orEmpty(), s("in")?.toDoubleOrNull(), s("out")?.toDoubleOrNull(), s("aux").orEmpty()) }.sortedBy { it.label }
    @Synchronized fun save(p: AiProvider) { p.problem()?.let { throw IllegalArgumentException(it) }
        prefs.edit { putStringSet("providers", prefs.getStringSet("providers", null).orEmpty() + p.id); fun s(k: String, v: String?) { putString("pr_${p.id}_$k", v) }; s("label", p.label); s("url", p.baseUrl); s("model", p.model); s("in", p.inputPerMTok?.toString()); s("out", p.outputPerMTok?.toString()); s("aux", p.auxModel) }; list.value = loadProviders() }
    @Synchronized fun remove(id: String) { prefs.edit { putStringSet("providers", prefs.getStringSet("providers", null).orEmpty() - id); listOf("label", "url", "model", "in", "out", "aux").forEach { remove("pr_${id}_$it") } }; list.value = loadProviders(); if (value.provider == id) update { it.copy(provider = "") } }

    /** Con qué puerto y ajustes se encendió el motor la última vez, y la tarea que quedó a medias. */
    var port: Int get() = prefs.getInt("port", 0); set(v) = prefs.edit { putInt("port", v) }
    var applied: String get() = prefs.getString("applied", null).orEmpty(); set(v) = prefs.edit { putString("applied", v) }
    var pending: String get() = prefs.getString("pending", null).orEmpty(); set(v) = prefs.edit { putString("pending", v) }
    var session: String get() = prefs.getString("session", null).orEmpty(); set(v) = prefs.edit { putString("session", v) }

    companion object { const val ROLE = "NUCLEO"; fun purse(c: CoreChoices) = Purse(ROLE, "NEXUS AGENT CORE", c.dailyUsd, c.monthlyUsd) }
}
