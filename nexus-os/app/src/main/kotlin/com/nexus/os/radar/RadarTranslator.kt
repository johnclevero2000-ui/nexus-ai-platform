package com.nexus.os.radar

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.nexus.os.core.radar.Glossary
import com.nexus.os.core.radar.Tongue
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.data.RadarDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** [text] en español, sacado de [lang]. */
data class Spanish(val text: String, val lang: String)

/** Traduce al español dentro del teléfono, sin tokens ni cuenta. Cada idioma es un modelo de Google de unos 30 MB que se descarga una vez. */
class RadarTranslator {
    private val clients = mutableMapOf<String, Translator>()
    private val identifier by lazy { LanguageIdentification.getClient() }
    private val manager by lazy { RemoteModelManager.getInstance() }
    @Volatile private var ready: Set<String>? = null

    private suspend fun <T> wait(seconds: Long, t: () -> com.google.android.gms.tasks.Task<T>): T = runInterruptible(Dispatchers.IO) { Tasks.await(t(), seconds, TimeUnit.SECONDS) }
    @Synchronized private fun client(lang: String) = clients.getOrPut(lang) { Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(lang).setTargetLanguage(TranslateLanguage.SPANISH).build()) }

    /** Idiomas ya descargados. */
    suspend fun languages(): Set<String> = ready ?: try { wait(20) { manager.getDownloadedModels(TranslateRemoteModel::class.java) }.map { it.language }.toSet().also { ready = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { emptySet() }
    suspend fun has(lang: String) = languages().let { lang in it && TranslateLanguage.SPANISH in it }

    /** Null si salió bien; si no, el motivo. */
    suspend fun download(wifiOnly: Boolean, lang: String = TranslateLanguage.ENGLISH): String? = try {
        if (TranslateLanguage.fromLanguageTag(lang) == null) "No sé traducir de ese idioma"
        else { wait(240) { client(lang).downloadModelIfNeeded(DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()) }; ready = null; null }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { "No pude descargar el traductor: ${e.message?.clip(120) ?: "se acabó el tiempo"}" }

    suspend fun remove(lang: String) { try { clients.remove(lang)?.close(); wait(30) { manager.deleteDownloadedModel(TranslateRemoteModel.Builder(lang).build()) } } catch (e: CancellationException) { throw e } catch (_: Exception) { } finally { ready = null } }

    /** Primero la escritura y las palabras; si no está claro, el identificador de idioma, que también funciona sin internet. */
    suspend fun detect(text: String): String {
        val quick = Tongue.of(text)
        if (quick != "en" || text.length < 12) return quick
        val id = try { wait(10) { identifier.identifyLanguage(text) } } catch (e: CancellationException) { throw e } catch (e: Exception) { "und" }
        return if (id == "und" || id.endsWith("-Latn")) quick else id.substringBefore('-')
    }

    /** Null si falta el modelo de ese idioma o la traducción no sirve: entonces se sigue viendo el original. */
    suspend fun spanish(text: String, name: String = "", lang: String? = null): Spanish? {
        val from = lang ?: detect(text)
        if (from == "es") return Spanish(text, "es")
        if (from.isEmpty() || TranslateLanguage.fromLanguageTag(from) == null || !has(from)) return null
        val out = try { wait(20) { client(from).translate(text) } } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
        return if (Glossary.usable(text, out)) Spanish(Glossary.repair(text, out, name), from) else null
    }
}

/** [need]: idiomas que hacen falta y todavía no están. */
data class TranslationState(val need: Set<String> = emptySet(), val downloading: String = "", val note: String = "", val done: Int = 0)

/**
 * Traduce las tarjetas en segundo plano, empezando por las que se están viendo. Cada traducción se guarda para siempre: solo se repite si el
 * autor cambia la descripción.
 */
class RadarTranslations(private val scope: CoroutineScope, private val dao: RadarDao, private val settings: RadarSettingsStore, private val translator: RadarTranslator, private val network: Network) {
    private val _state = MutableStateFlow(TranslationState())
    val state: StateFlow<TranslationState> = _state.asStateFlow()
    private val turn = Mutex()
    private var visible: Job? = null
    private val tried = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Las tarjetas que se ven ahora. Al pasar de largo, las anteriores dejan de tener prisa. */
    fun see(ids: List<Long>) { if (!settings.value.translate || ids.isEmpty()) return; visible?.cancel(); visible = scope.launch { delay(120); run(ids) } }
    /** Lo último que se encontró, sin prisa. */
    suspend fun recent(n: Int = 60) { if (settings.value.translate) run(dao.toTranslate(System.currentTimeMillis() - 3 * 86_400_000L, n)) }

    /** [download]: falso cuando hay prisa, por ejemplo antes de un aviso: entonces solo se traduce si el idioma ya está en el teléfono. */
    suspend fun run(ids: List<Long>, download: Boolean = true) = turn.withLock {
        for (id in dao.untranslated(ids.take(200)).let { l -> ids.filter { it in l } }) {
            val r = dao.repo(id) ?: continue
            val lang = r.lang.ifEmpty { translator.detect(r.description) }
            if (lang != "es" && lang.isNotEmpty() && !translator.has(lang) && (!download || !fetch(lang))) continue
            val t = translator.spanish(r.description, r.name, lang) ?: continue
            dao.setSpanish(id, t.text, t.lang, if (t.lang == "es") "" else t.text.fold())
            _state.update { it.copy(done = it.done + 1) }
        }
    }

    /** Descarga un idioma, solo con Wi-Fi salvo que el usuario lo pida. Un fallo no se repite en una hora. */
    suspend fun fetch(lang: String, now: Boolean = false): Boolean {
        if (translator.has(lang)) return true
        if (!now && (network.metered() || !network.online())) { _state.update { it.copy(need = it.need + lang, note = if (network.online()) "Esperando una red Wi-Fi para descargar el traductor (unos 30 MB por idioma)" else "Sin conexión para descargar el traductor") }; return false }
        if (!now && System.currentTimeMillis() - (tried[lang] ?: 0) < 3_600_000L) return false
        tried[lang] = System.currentTimeMillis()
        _state.update { it.copy(downloading = lang) }
        val error = translator.download(!now, lang)
        _state.update { it.copy(downloading = "", need = if (error == null) it.need - lang else it.need + lang, note = error.orEmpty()) }
        return error == null
    }
}
