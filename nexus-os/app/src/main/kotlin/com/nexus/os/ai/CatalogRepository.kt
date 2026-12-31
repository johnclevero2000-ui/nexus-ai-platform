package com.nexus.os.ai

import com.nexus.os.core.ai.ModelCatalog
import com.nexus.os.core.ai.ModelInfo
import com.nexus.os.core.ai.OpenUncensoredClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Catálogo de modelos descubierto en el proveedor. Se guarda un día para no repetir la descarga. */
class CatalogRepository(private val client: OpenUncensoredClient, private val file: File, scope: CoroutineScope) {
    private val state = MutableStateFlow<List<ModelInfo>>(emptyList())
    val models: StateFlow<List<ModelInfo>> = state.asStateFlow()
    private val mutex = Mutex()
    private val scores = File(file.parentFile, file.nameWithoutExtension + "-puntuaciones.json")
    @Volatile private var asked = false
    /** Cuándo se bajaron las puntuaciones, o 0 si no hay. */
    val ratedAt: Long get() = scores.lastModified()

    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock { if (state.value.isEmpty() && file.exists()) runCatching { state.value = rate(ModelCatalog.parse(file.readText())) } }
        }
    }

    val updatedAt: Long get() = file.lastModified()

    /** Los precios se usan para presupuestar, así que un catálogo viejo se renueva antes de gastar. */
    suspend fun current(): List<ModelInfo> {
        if (state.value.isNotEmpty() && System.currentTimeMillis() - updatedAt < MAX_AGE) {
            // Al actualizar la aplicación el catálogo puede estar al día y las puntuaciones no haberse bajado nunca.
            if (!scores.exists() && !asked) mutex.withLock { withContext(Dispatchers.IO) { fetchScores(); state.value = rate(state.value) } }
            return state.value
        }
        return runCatching { refresh() }.getOrElse { if (state.value.isNotEmpty()) state.value else throw it }
    }

    suspend fun refresh(): List<ModelInfo> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val body = client.modelsJson()
            val parsed = ModelCatalog.parse(body)
            check(parsed.isNotEmpty()) { "El proveedor devolvió un catálogo vacío" }
            file.writeText(body); fetchScores()
            rate(parsed).also { state.value = it }
        }
    }

    /** Sin puntuaciones todo sigue funcionando: se elige por precio. Si falla la descarga, valen las anteriores durante un mes. */
    private suspend fun fetchScores() { asked = true
        try { val body = client.rankingsJson(); if (ModelCatalog.quality(body).size >= 2) scores.writeText(body) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
    }
    private fun rate(models: List<ModelInfo>): List<ModelInfo> = ModelCatalog.rated(models, if (scores.exists() && System.currentTimeMillis() - scores.lastModified() < SCORES_AGE) runCatching { ModelCatalog.quality(scores.readText()) }.getOrDefault(emptyMap()) else emptyMap())

    private companion object { const val MAX_AGE = 24 * 3_600_000L; const val SCORES_AGE = 30 * MAX_AGE }
}
