package com.nexus.os.data

import android.content.Context
import androidx.core.content.edit
import com.nexus.os.core.ai.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    val dailyUsd: Double = 0.10,
    val monthlyUsd: Double = 2.0,
    /** Null = elección automática del más económico. */
    val chatModel: String? = null,
    val agentModel: String? = null,
    val visionModel: String? = null,
    /** Reglas propias del agente: palabras y aplicaciones que siempre piden permiso. */
    val askWords: Set<String> = emptySet(),
    val askApps: Set<String> = emptySet(),
    val speakReplies: Boolean = false,
    /** Permite enviar capturas al proveedor. Apagado hasta que el usuario lo active. */
    val allowImages: Boolean = false,
    val cacheEnabled: Boolean = true,
    val bubble: Boolean = true,
    val agentMaxSteps: Int = 15,
    val blockedPackages: Set<String> = emptySet(),
    /** Ahorro extremo: menos contexto, modelos económicos siempre, OCR antes que imágenes. */
    val saver: Boolean = true,
    /** Guardar sin preguntar datos inequívocos que cuentas de ti («vivo en…»). */
    val autoMemory: Boolean = true,
    /** Aplicaciones en las que se permite enseñar y ejecutar habilidades. Vacío: ninguna. */
    val learnApps: Set<String> = emptySet(),
    /** Botón ENSEÑAR junto a la burbuja. */
    val teachButton: Boolean = true,
    /** Reducir movimiento, aparte de lo que diga Android. */
    val calm: Boolean = false,
) {
    val profile: Profile get() = Profile.of(saver)
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<Settings> = state.asStateFlow()
    val value: Settings get() = state.value

    private fun load() = Settings().let { d ->
        Settings(
            dailyUsd = prefs.getString("dailyUsd", null)?.toDoubleOrNull() ?: d.dailyUsd,
            monthlyUsd = prefs.getString("monthlyUsd", null)?.toDoubleOrNull() ?: d.monthlyUsd,
            chatModel = prefs.getString("chatModel", null),
            agentModel = prefs.getString("agentModel", null),
            visionModel = prefs.getString("visionModel", null),
            askWords = prefs.getStringSet("askWords", null)?.toSet() ?: emptySet(), askApps = prefs.getStringSet("askApps", null)?.toSet() ?: emptySet(),
            speakReplies = prefs.getBoolean("speakReplies", d.speakReplies),
            allowImages = prefs.getBoolean("allowImages", d.allowImages),
            cacheEnabled = prefs.getBoolean("cacheEnabled", d.cacheEnabled),
            bubble = prefs.getBoolean("bubble", d.bubble),
            agentMaxSteps = prefs.getInt("agentMaxSteps", d.agentMaxSteps),
            blockedPackages = prefs.getStringSet("blockedPackages", null)?.toSet() ?: d.blockedPackages,
            saver = prefs.getBoolean("saver", d.saver),
            autoMemory = prefs.getBoolean("autoMemory", d.autoMemory),
            learnApps = prefs.getStringSet("learnApps", null)?.toSet() ?: d.learnApps,
            teachButton = prefs.getBoolean("teachButton", d.teachButton),
            calm = prefs.getBoolean("calm", d.calm),
        )
    }

    @Synchronized
    fun update(change: (Settings) -> Settings) {
        val s = change(state.value)
        prefs.edit {
            putString("dailyUsd", s.dailyUsd.toString())
            putString("monthlyUsd", s.monthlyUsd.toString())
            putString("chatModel", s.chatModel)
            putString("agentModel", s.agentModel)
            putString("visionModel", s.visionModel)
            putStringSet("askWords", s.askWords); putStringSet("askApps", s.askApps)
            putBoolean("speakReplies", s.speakReplies)
            putBoolean("allowImages", s.allowImages)
            putBoolean("cacheEnabled", s.cacheEnabled)
            putBoolean("bubble", s.bubble)
            putInt("agentMaxSteps", s.agentMaxSteps)
            putStringSet("blockedPackages", s.blockedPackages)
            putBoolean("saver", s.saver)
            putBoolean("autoMemory", s.autoMemory)
            putStringSet("learnApps", s.learnApps)
            putBoolean("teachButton", s.teachButton)
            putBoolean("calm", s.calm)
        }
        state.value = s
    }
}
