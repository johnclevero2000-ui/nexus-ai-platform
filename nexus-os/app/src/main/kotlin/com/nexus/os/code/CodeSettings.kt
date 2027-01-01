package com.nexus.os.code

import android.content.Context
import androidx.core.content.edit
import com.nexus.os.ai.Purse
import com.nexus.os.core.code.AgentLimits
import com.nexus.os.core.code.ModelProfile
import com.nexus.os.core.code.Permission
import com.nexus.os.core.code.ToolKind
import com.nexus.os.core.code.ToolPolicy
import com.nexus.os.data.CodeProject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CodeSettings(
    val monthlyUsd: Double = 1.0, val taskUsd: Double = 0.05, val steps: Int = 15, val retries: Int = 3,
    /** Tokens de proyecto que se mandan al empezar. */
    val contextTokens: Int = 6_000, val answerTokens: Int = 3_000,
    val profile: ModelProfile = ModelProfile.AUTO,
    /** Modelos fijados por perfil; sin fijar, se eligen solos. */
    val models: Map<ModelProfile, String> = emptyMap(),
    /** Resultado de tu prueba de compatibilidad, por modelo. */
    val verified: Set<String> = emptySet(), val failed: Set<String> = emptySet(),
    val team: Boolean = false, val aiComplete: Boolean = false, val wordWrap: Boolean = false, val minimap: Boolean = false, val textSize: Int = 13,
    val previewNet: Boolean = false, val maxZipMb: Int = 120,
    /** Identificador público de tu GitHub App, si creas una. No es un secreto. */
    val githubApp: String = "",
    /** Moneda de las páginas y bots nuevos. */
    val money: String = "S/",
    /** Desde cuándo cada proyecto nuevo tiene su propia dirección en la vista previa. */
    val isolatedSince: Long = 0,
    val active: Long = 0,
) {
    val limits get() = AgentLimits(steps, retries, taskUsd, contextTokens, answerTokens, team)
    fun purse(model: String?) = Purse(ROLE, "NEXUS CODE", 1_000_000.0, monthlyUsd, model)
    companion object { const val ROLE = "CODE" }
}

class CodeSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("code", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<CodeSettings> = state.asStateFlow()
    val value get() = state.value

    private fun load(): CodeSettings { val d = CodeSettings(); fun set(k: String) = prefs.getStringSet(k, null)?.toSet() ?: emptySet()
        return CodeSettings(prefs.getString("monthlyUsd", null)?.toDoubleOrNull() ?: d.monthlyUsd, prefs.getString("taskUsd", null)?.toDoubleOrNull() ?: d.taskUsd, prefs.getInt("steps", d.steps), prefs.getInt("retries", d.retries), prefs.getInt("contextTokens", d.contextTokens), prefs.getInt("answerTokens", d.answerTokens),
            ModelProfile.entries.firstOrNull { it.name == prefs.getString("profile", null) } ?: d.profile, ModelProfile.entries.mapNotNull { p -> prefs.getString("model_${p.name}", null)?.let { p to it } }.toMap(), set("verified"), set("failed"),
            prefs.getBoolean("team", d.team), prefs.getBoolean("aiComplete", d.aiComplete), prefs.getBoolean("wordWrap", d.wordWrap), prefs.getBoolean("minimap", d.minimap), prefs.getInt("textSize", d.textSize), prefs.getBoolean("previewNet", d.previewNet), prefs.getInt("maxZipMb", d.maxZipMb), prefs.getString("githubApp", "").orEmpty(), prefs.getString("money", null) ?: d.money, prefs.getLong("isolatedSince", 0).let { if (it > 0) it else System.currentTimeMillis().also { now -> prefs.edit { putLong("isolatedSince", now) } } }, prefs.getLong("active", 0)) }

    @Synchronized fun update(change: (CodeSettings) -> CodeSettings) {
        // La fecha no es un ajuste: volver a los de fábrica no debe cambiar dónde guardó cada página lo suyo.
        val s = change(state.value).let { it.copy(isolatedSince = state.value.isolatedSince, monthlyUsd = it.monthlyUsd.coerceIn(0.0, 1_000.0), taskUsd = it.taskUsd.coerceIn(0.0, 100.0), steps = it.steps.coerceIn(1, 60), retries = it.retries.coerceIn(1, 6), contextTokens = it.contextTokens.coerceIn(1_000, 60_000), answerTokens = it.answerTokens.coerceIn(500, 16_000), textSize = it.textSize.coerceIn(9, 24), maxZipMb = it.maxZipMb.coerceIn(5, 500)) }
        prefs.edit {
            putString("monthlyUsd", s.monthlyUsd.toString()); putString("taskUsd", s.taskUsd.toString()); putInt("steps", s.steps); putInt("retries", s.retries); putInt("contextTokens", s.contextTokens); putInt("answerTokens", s.answerTokens); putString("profile", s.profile.name)
            ModelProfile.entries.forEach { p -> if (s.models[p] == null) remove("model_${p.name}") else putString("model_${p.name}", s.models[p]) }
            putStringSet("verified", s.verified); putStringSet("failed", s.failed); putBoolean("team", s.team); putBoolean("aiComplete", s.aiComplete); putBoolean("wordWrap", s.wordWrap); putBoolean("minimap", s.minimap); putInt("textSize", s.textSize); putBoolean("previewNet", s.previewNet); putInt("maxZipMb", s.maxZipMb); putString("githubApp", s.githubApp); putString("money", s.money); putLong("active", s.active)
        }
        state.value = s
    }
}

/** Permisos por proyecto: «WRITE=AUTO,RUN=ASK». Lo que falte usa el valor de fábrica. Publicar nunca pasa de «Preguntar». */
fun CodeProject.permissionMap(): Map<ToolKind, Permission> = ToolPolicy.DEFAULT + permissions.split(',').mapNotNull { x -> val (k, v) = x.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null; val kind = ToolKind.entries.firstOrNull { it.name == k } ?: return@mapNotNull null; Permission.entries.firstOrNull { it.name == v }?.let { kind to if (kind == ToolKind.PUBLISH && it == Permission.AUTO) Permission.ASK else it } }
fun CodeProject.with(kind: ToolKind, p: Permission) = copy(permissions = (permissionMap() + (kind to p)).entries.joinToString(",") { "${it.key.name}=${it.value.name}" })
