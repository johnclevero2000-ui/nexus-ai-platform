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

    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock { if (state.value.isEmpty() && file.exists()) runCatching { state.value = ModelCatalog.parse(file.readText()) } }
        }
    }

    val updatedAt: Long get() = file.lastModified()

    /** Los precios se usan para presupuestar, así que un catálogo viejo se renueva antes de gastar. */
    suspend fun current(): List<ModelInfo> {
        if (state.value.isNotEmpty() && System.currentTimeMillis() - updatedAt < MAX_AGE) return state.value
        return runCatching { refresh() }.getOrElse { if (state.value.isNotEmpty()) state.value else throw it }
    }

    suspend fun refresh(): List<ModelInfo> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val body = client.modelsJson()
            val parsed = ModelCatalog.parse(body)
            check(parsed.isNotEmpty()) { "El proveedor devolvió un catálogo vacío" }
            file.writeText(body)
            parsed.also { state.value = it }
        }
    }

    private companion object { const val MAX_AGE = 24 * 3_600_000L }
}
