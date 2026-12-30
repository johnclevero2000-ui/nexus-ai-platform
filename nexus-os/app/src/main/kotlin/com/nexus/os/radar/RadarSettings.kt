package com.nexus.os.radar

import android.content.Context
import androidx.core.content.edit
import com.nexus.os.ai.Purse
import com.nexus.os.core.radar.AlertRules
import com.nexus.os.core.radar.Bands
import com.nexus.os.core.radar.Defaults
import com.nexus.os.core.radar.Interest
import com.nexus.os.core.radar.InterestCodec
import com.nexus.os.core.radar.Level
import com.nexus.os.core.radar.Special
import com.nexus.os.core.radar.Weights
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** [minutes] es aproximado: Android agrupa el trabajo en segundo plano para ahorrar batería. */
enum class RadarMode(val label: String, val minutes: Int, val detail: String) {
    MANUAL("Manual", 0, "Solo cuando pulses buscar"), ECO("Eco", 60, "Cada hora, aproximadamente"), NORMAL("Normal", 30, "Cada 30 minutos, aproximadamente"), FAST("Rápido", 15, "Cada 15 minutos, el mínimo que permite Android"),
}

enum class DigestKind(val label: String, val title: String, val hours: Int) {
    MORNING("De la mañana", "Resumen de la mañana", 12), NIGHT("Nocturno", "Resumen de la noche", 14), DAILY("Diario", "Resumen del día", 24), WEEKLY("Semanal (domingos)", "Resumen de la semana", 168),
}

data class RadarSettings(
    val mode: RadarMode = RadarMode.NORMAL,
    /** Minutos entre consultas con la pantalla del radar abierta. Cero = apagado. */
    val activeMinutes: Int = 0,
    val wifiOnly: Boolean = false,
    val notifyWifiOnly: Boolean = false,
    val rules: AlertRules = AlertRules(),
    val weights: Weights = Weights(),
    val bands: Bands = Bands(),
    val interests: List<Interest> = Defaults.interests,
    /** Aprender de tus marcas. Apagado hasta que lo autorices. */
    val learning: Boolean = false,
    val autoAnalysis: Boolean = false,
    val dailyUsd: Double = 0.02,
    val monthlyUsd: Double = 0.20,
    /** Null = el más económico. */
    val model: String? = null,
    /** Minuto del día de cada resumen activado. */
    val digests: Map<DigestKind, Int> = emptyMap(),
    val afterOffline: Boolean = true,
    /** Que la IA redacte los resúmenes. */
    val aiDigest: Boolean = false,
    /** Puntuación mínima para guardar un proyecto. */
    val keepFrom: Int = 40,
    val keepDays: Int = 45,
    val keepMax: Int = 5_000,
    val compact: Boolean = false,
    /** Traducir las descripciones en el teléfono. */
    val translate: Boolean = true,
    /** Temas que marcaste como críticos: suenan aunque puntúen bajo. */
    val critical: Set<String> = emptySet(),
    /** Mostrar el avatar de cada proyecto. Se descarga de GitHub la primera vez. */
    val avatars: Boolean = true,
) { val purse get() = Purse(ROLE, "Radar", dailyUsd, monthlyUsd, model); companion object { const val ROLE = "RADAR" } }

class RadarSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("radar", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<RadarSettings> = state.asStateFlow()
    val value get() = state.value

    private fun ints(k: String, d: List<Int>) = prefs.getString(k, null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == d.size } ?: d

    private fun load() = RadarSettings().let { d ->
        // Hasta la 0.5 había seis pesos y otro umbral. Lo que el usuario cambió se conserva; lo que seguía de fábrica pasa a lo nuevo.
        val oldWeights = ints("weights", listOf(30, 20, 15, 15, 10, 10)); val w = ints("weights2", if (oldWeights == listOf(30, 20, 15, 15, 10, 10)) d.weights.list else listOf(oldWeights[0], oldWeights[1], oldWeights[2], oldWeights[3], oldWeights[4], oldWeights[5], d.weights.maturity, d.weights.nexus))
        val old = ints("rules", listOf(75, 6, 22 * 60, 7 * 60)); val b = ints("bands", listOf(90, 75, 60, 40)); val r = ints("rules2", listOf(if (old[0] == 75) d.rules.minScore else old[0], old[1], old[2], old[3], maxOf(d.rules.high, old[0] + 1).coerceAtMost(100), d.rules.sound.ordinal)); val k = ints("keep", listOf(d.keepFrom, d.keepDays, d.keepMax))
        RadarSettings(
            mode = RadarMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: d.mode, activeMinutes = prefs.getInt("activeMinutes", 0), wifiOnly = prefs.getBoolean("wifiOnly", false), notifyWifiOnly = prefs.getBoolean("notifyWifiOnly", false),
            rules = AlertRules(prefs.getBoolean("alerts", true), r[0], r[1], prefs.getBoolean("group", true), r[2], r[3], r[4], Level.entries.getOrElse(r[5]) { d.rules.sound }, prefs.getString("specials", null)?.split(',')?.mapNotNull { n -> Special.entries.firstOrNull { it.name == n } }?.toSet() ?: d.rules.specials), weights = Weights(w[0], w[1], w[2], w[3], w[4], w[5], w[6], w[7]), bands = Bands(b[0], b[1], b[2], b[3]).let { if (it.problem() == null) it else d.bands },
            interests = prefs.getString("interests", null)?.let(InterestCodec::decode) ?: d.interests, learning = prefs.getBoolean("learning", false), autoAnalysis = prefs.getBoolean("autoAnalysis", false),
            dailyUsd = prefs.getString("dailyUsd", null)?.toDoubleOrNull() ?: d.dailyUsd, monthlyUsd = prefs.getString("monthlyUsd", null)?.toDoubleOrNull() ?: d.monthlyUsd, model = prefs.getString("model", null),
            digests = DigestKind.entries.mapNotNull { x -> prefs.getInt("digest_${x.name}", -1).takeIf { it >= 0 }?.let { x to it } }.toMap(), afterOffline = prefs.getBoolean("afterOffline", true), aiDigest = prefs.getBoolean("aiDigest", false),
            keepFrom = k[0], keepDays = k[1], keepMax = k[2], compact = prefs.getBoolean("compact", false), translate = prefs.getBoolean("translate2", true), avatars = prefs.getBoolean("avatars", true), critical = prefs.getString("critical", null)?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet(),
        )
    }

    @Synchronized fun update(change: (RadarSettings) -> RadarSettings) {
        val s = change(state.value)
        prefs.edit {
            putString("mode", s.mode.name); putInt("activeMinutes", s.activeMinutes); putBoolean("wifiOnly", s.wifiOnly); putBoolean("notifyWifiOnly", s.notifyWifiOnly)
            putBoolean("alerts", s.rules.enabled); putBoolean("group", s.rules.group); putString("rules2", s.rules.run { listOf(minScore, maxPerHour, quietFrom, quietTo, high, sound.ordinal) }.joinToString(",")); putString("specials", s.rules.specials.joinToString(",") { it.name }); putString("critical", s.critical.joinToString("\n") { it.replace('\n', ' ') })
            putString("weights2", s.weights.list.joinToString(",")); putString("bands", s.bands.run { listOf(top, high, mid, low) }.joinToString(","))
            putString("interests", InterestCodec.encode(s.interests)); putBoolean("learning", s.learning); putBoolean("autoAnalysis", s.autoAnalysis); putString("dailyUsd", s.dailyUsd.toString()); putString("monthlyUsd", s.monthlyUsd.toString()); putString("model", s.model)
            DigestKind.entries.forEach { putInt("digest_${it.name}", s.digests[it] ?: -1) }; putBoolean("afterOffline", s.afterOffline); putBoolean("aiDigest", s.aiDigest)
            putString("keep", listOf(s.keepFrom, s.keepDays, s.keepMax).joinToString(",")); putBoolean("compact", s.compact); putBoolean("translate2", s.translate); putBoolean("avatars", s.avatars)
        }
        state.value = s
    }
}
