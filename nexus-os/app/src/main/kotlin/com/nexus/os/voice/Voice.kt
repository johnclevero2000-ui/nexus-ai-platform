package com.nexus.os.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class ListenState(val listening: Boolean = false, val partial: String = "", val level: Float = 0f, val error: String? = null)

/** Dictado con el reconocedor de Android; usa el que funciona sin conexión cuando el teléfono lo tiene. Hilo principal. */
class Listener(private val context: Context) {
    private val state = MutableStateFlow(ListenState())
    val flow: StateFlow<ListenState> = state.asStateFlow()
    private var recognizer: SpeechRecognizer? = null

    /** El último dictado usó el reconocedor sin conexión. */
    var offline = false; private set

    fun start(onText: (String) -> Unit) {
        stop()
        val offline = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        if (!offline && !SpeechRecognizer.isRecognitionAvailable(context)) {
            state.value = ListenState(error = "Este teléfono no tiene un servicio de reconocimiento de voz activo")
            return
        }
        listen(offline, onText)
    }

    private fun listen(offline: Boolean, onText: (String) -> Unit) {
        this.offline = offline
        val r = if (offline) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { state.value = ListenState(listening = true) }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(db: Float) { state.value = state.value.copy(level = (db / 10f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(b: ByteArray?) = Unit
            override fun onEndOfSpeech() { state.value = state.value.copy(level = 0f) }
            override fun onEvent(t: Int, p: Bundle?) = Unit
            override fun onPartialResults(p: Bundle?) { best(p)?.let { state.value = state.value.copy(partial = it) } }
            override fun onResults(p: Bundle?) { release(); val text = best(p); state.value = ListenState(error = if (text == null) explain(SpeechRecognizer.ERROR_NO_MATCH) else null); text?.let(onText) }
            override fun onError(code: Int) {
                release()
                // El idioma puede no estar descargado para uso sin conexión: se prueba con el reconocedor normal.
                val missing = code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                if (offline && missing && SpeechRecognizer.isRecognitionAvailable(context)) listen(false, onText) else state.value = ListenState(error = explain(code))
            }
        })
        state.value = ListenState(listening = true)
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language().toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
        )
    }

    fun stop() { release(); state.value = ListenState() }
    fun clearError() { state.value = state.value.copy(error = null) }
    private fun release() { recognizer?.destroy(); recognizer = null }
    private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    private fun explain(code: Int) = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No escuché nada. Inténtalo de nuevo"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Falta el permiso de micrófono"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "El reconocimiento de voz necesita conexión"
        SpeechRecognizer.ERROR_AUDIO -> "No pude usar el micrófono"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "El español no está instalado en el reconocimiento de voz"
        else -> "Falló el reconocimiento de voz (código $code)"
    }
}

/** Voz de salida. El motor se carga al hablar por primera vez y se libera al cerrar la app. */
class Speaker(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null

    @Synchronized
    fun speak(text: String) {
        val engine = tts
        if (engine == null) {
            pending = text
            tts = TextToSpeech(context) { status -> onInit(status) }
        } else if (ready) say(engine, text) else pending = text
    }

    @Synchronized
    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) { tts = null; pending = null; return }
        engine.setLanguage(language())
        ready = true
        pending?.let { say(engine, it) }
        pending = null
    }

    private fun say(engine: TextToSpeech, text: String) {
        val max = TextToSpeech.getMaxSpeechInputLength() - 100
        text.replace(Regex("[*#`_>]"), "").chunked(max).take(6).forEachIndexed { i, part ->
            engine.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "nexus-$i")
        }
    }

    @Synchronized
    fun stop() { pending = null; tts?.stop() }

    class Measure(val engine: String, val language: String, val bytes: Long)

    /** Genera audio en un archivo temporal: comprueba el motor sin depender del altavoz. */
    suspend fun measure(text: String): Measure {
        val file = java.io.File(context.cacheDir, "voz.wav")
        val started = CompletableDeferred<Int>()
        val finished = CompletableDeferred<Boolean>()
        val engine = TextToSpeech(context) { started.complete(it) }
        try {
            if (withTimeoutOrNull(12_000) { started.await() } != TextToSpeech.SUCCESS) return Measure("no hay ningún motor de voz disponible", "", 0)
            val name = engine.defaultEngine ?: "motor desconocido"
            if (engine.setLanguage(language()) < TextToSpeech.LANG_AVAILABLE) return Measure("$name no tiene el español instalado", "", 0)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { finished.complete(true) }
                @Deprecated("Android aún exige implementarlo") override fun onError(id: String?) { finished.complete(false) }
                override fun onError(id: String?, code: Int) { finished.complete(false) }
            })
            engine.synthesizeToFile(text, null, file, "medida")
            withTimeoutOrNull(25_000) { finished.await() }
            return Measure(name, engine.voice?.locale?.displayName ?: language().displayName, file.length())
        } finally {
            engine.shutdown()
            file.delete()
        }
    }
}

internal fun language(): Locale = Locale.getDefault().takeIf { it.language == "es" } ?: Locale("es", "PE")
