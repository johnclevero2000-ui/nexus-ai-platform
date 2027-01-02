package com.nexus.os.hermes

import android.content.Context
import androidx.core.content.edit
import com.nexus.os.ai.Purse
import com.nexus.os.core.hermes.AiProvider
import com.nexus.os.core.hermes.Autonomy
import com.nexus.os.core.hermes.CoreChoices
import com.nexus.os.core.hermes.CoreAgent
import com.nexus.os.core.hermes.CoreAgents
import com.nexus.os.core.hermes.OwnTool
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
        prefs.getBoolean("memory", d.memory), prefs.getBoolean("learn", d.learn), prefs.getString("provider", null).orEmpty(), prefs.getBoolean("strong", d.strong), prefs.getStringSet("asleep", null)?.toSet().orEmpty(), prefs.getInt("idle", d.idleMinutes), prefs.getBoolean("lean", d.lean)) }

    @Synchronized fun update(change: (CoreChoices) -> CoreChoices) {
        val s = change(state.value).let { it.copy(dailyUsd = it.dailyUsd.coerceIn(0.0, 100.0), monthlyUsd = it.monthlyUsd.coerceIn(0.0, 1_000.0), taskTokens = it.taskTokens.coerceIn(20_000, 2_000_000), turns = it.turns.coerceIn(3, 60), answerTokens = it.answerTokens.coerceIn(500, 16_000)) }
        prefs.edit { putString("mode", s.mode.name); ToolGroup.entries.forEach { g -> s.permits[g].let { if (it == null) remove("p_${g.name}") else putString("p_${g.name}", it.name) } }; putString("daily", s.dailyUsd.toString()); putString("monthly", s.monthlyUsd.toString()); putInt("taskTokens", s.taskTokens); putInt("turns", s.turns); putInt("answer", s.answerTokens)
            putBoolean("memory", s.memory); putBoolean("learn", s.learn); putString("provider", s.provider); putBoolean("strong", s.strong); putStringSet("asleep", s.asleep); putInt("idle", s.idleMinutes); putBoolean("lean", s.lean) }
        state.value = s
    }

    private fun loadProviders() = prefs.getStringSet("providers", null).orEmpty().mapNotNull { id -> fun s(k: String): String? { return prefs.getString("pr_${id}_$k", null) }; AiProvider(id, s("label") ?: return@mapNotNull null, s("url").orEmpty(), s("model").orEmpty(), s("in")?.toDoubleOrNull(), s("out")?.toDoubleOrNull(), s("aux").orEmpty()) }.sortedBy { it.label }
    @Synchronized fun save(p: AiProvider) { p.problem()?.let { throw IllegalArgumentException(it) }
        prefs.edit { putStringSet("providers", prefs.getStringSet("providers", null).orEmpty() + p.id); fun s(k: String, v: String?) { putString("pr_${p.id}_$k", v) }; s("label", p.label); s("url", p.baseUrl); s("model", p.model); s("in", p.inputPerMTok?.toString()); s("out", p.outputPerMTok?.toString()); s("aux", p.auxModel) }; list.value = loadProviders() }
    @Synchronized fun remove(id: String) { prefs.edit { putStringSet("providers", prefs.getStringSet("providers", null).orEmpty() - id); listOf("label", "url", "model", "in", "out", "aux").forEach { remove("pr_${id}_$it") } }; list.value = loadProviders(); if (value.provider == id) update { it.copy(provider = "") } }

    // --- Especialistas y herramientas propias ---

    private val mine = MutableStateFlow(CoreAgents.decode(prefs.getString("agents", null).orEmpty())); val agents: StateFlow<List<CoreAgent>> = mine.asStateFlow()
    private val chosen = MutableStateFlow(prefs.getString("agent", null) ?: CoreAgents.AUTO); val agent: StateFlow<String> = chosen.asStateFlow()
    fun all(): List<CoreAgent> = CoreAgents.BUILT_IN + mine.value
    fun choose(id: String) { prefs.edit { putString("agent", id) }; chosen.value = id }
    @Synchronized fun saveAgent(a: CoreAgent) { a.problem()?.let { throw IllegalArgumentException(it) }; keep(mine.value.filterNot { it.id == a.id } + a) }
    @Synchronized fun removeAgent(id: String) { keep(mine.value.filterNot { it.id == id }); if (chosen.value == id) choose(CoreAgents.AUTO) }
    private fun keep(l: List<CoreAgent>) { prefs.edit { putString("agents", CoreAgents.encode(l)) }; mine.value = CoreAgents.decode(CoreAgents.encode(l)) }
    /** Lo que gastó hoy un especialista. */
    fun spent(id: String): Double = prefs.getString("gasto_$id", null)?.split('|')?.takeIf { it[0] == java.time.LocalDate.now().toString() }?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
    @Synchronized fun addSpent(id: String, usd: Double) = prefs.edit { putString("gasto_$id", "${java.time.LocalDate.now()}|${spent(id) + usd}") }

    private val kit = MutableStateFlow(OwnTool.decode(prefs.getString("tools", null).orEmpty())); val tools: StateFlow<List<OwnTool>> = kit.asStateFlow()
    @Synchronized fun saveTool(t: OwnTool) { require(t.tested || !t.on); if (t.on && kit.value.count { it.on && it.name != t.name } >= OwnTool.MAX) throw CoreException("Ya hay ${OwnTool.MAX} encendidas. Cada una ocupa tokens en todas las consultas: apaga alguna"); store(kit.value.filterNot { it.name == t.name } + t) }
    @Synchronized fun removeTool(name: String) = store(kit.value.filterNot { it.name == name })
    private fun store(l: List<OwnTool>) { val s = l.sortedBy { it.name }; prefs.edit { putString("tools", OwnTool.encode(s)) }; kit.value = s }

    /** Cuándo toca la próxima tarea programada, en milisegundos. Cero: ninguna. */
    var wakeAt: Long get() = prefs.getLong("wakeAt", 0); set(v) = prefs.edit { putLong("wakeAt", v) }
    var history: List<String> get() = prefs.getString("history", null)?.split('\u0001')?.filter { it.isNotEmpty() }.orEmpty(); set(v) = prefs.edit { putString("history", v.takeLast(60).joinToString("\u0001")) }

    /** Con qué puerto y ajustes se encendió el motor la última vez, y la tarea que quedó a medias. */
    var port: Int get() = prefs.getInt("port", 0); set(v) = prefs.edit { putInt("port", v) }
    var applied: String get() = prefs.getString("applied", null).orEmpty(); set(v) = prefs.edit { putString("applied", v) }
    var pending: String get() = prefs.getString("pending", null).orEmpty(); set(v) = prefs.edit { putString("pending", v) }
    var session: String get() = prefs.getString("session", null).orEmpty(); set(v) = prefs.edit { putString("session", v) }

    companion object { const val ROLE = "NUCLEO"; fun purse(c: CoreChoices) = Purse(ROLE, "NEXUS AGENT CORE", c.dailyUsd, c.monthlyUsd) }
}
