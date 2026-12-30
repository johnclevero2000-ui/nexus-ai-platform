package com.nexus.os.radar

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.nexus.os.core.util.clip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.TimeUnit

/** Traduce al español dentro del teléfono, sin tokens ni cuenta. Necesita descargar una vez un modelo de Google de unos 30 MB. */
class RadarTranslator {
    private val client by lazy { Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.SPANISH).build()) }

    /** Null si salió bien; si no, el motivo. */
    suspend fun download(wifiOnly: Boolean): String? = try {
        runInterruptible(Dispatchers.IO) { Tasks.await(client.downloadModelIfNeeded(DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()), 4, TimeUnit.MINUTES) }
        null
    } catch (e: CancellationException) { throw e } catch (e: Exception) { "No pude descargar el modelo de traducción: ${e.message?.clip(120) ?: "se acabó el tiempo"}" }

    suspend fun spanish(text: String): String? = try {
        if (Regex("[áéíóúñ¿¡]| (?:para|que|con|una) ").containsMatchIn(text)) text
        else runInterruptible(Dispatchers.IO) { Tasks.await(client.translate(text), 20, TimeUnit.SECONDS) }?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
}
