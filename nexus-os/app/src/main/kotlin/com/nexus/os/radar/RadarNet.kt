package com.nexus.os.radar

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nexus.os.core.radar.ApkInfo
import com.nexus.os.core.radar.ApkReader
import com.nexus.os.core.radar.BadResponse
import com.nexus.os.core.radar.Http
import com.nexus.os.core.radar.RadarMemory
import com.nexus.os.core.radar.Reply
import com.nexus.os.core.radar.Service
import com.nexus.os.core.radar.Sources
import com.nexus.os.data.RadarDao
import com.nexus.os.data.RadarSyncState
import com.nexus.os.data.RadarUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Lectura por HTTPS con lo que trae Android. Sigue como mucho tres redirecciones, y nunca lleva el permiso de GitHub a otro servidor. */
class UrlHttp : Http {
    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Reply = runInterruptible(Dispatchers.IO) {
        var at = url
        repeat(4) {
            val c = URL(at).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 12_000; c.readTimeout = 25_000; c.instanceFollowRedirects = false
                val home = URI(at).host == URI(url).host
                headers.forEach { (k, v) -> if (home || k != "Authorization" && k != "If-None-Match") c.setRequestProperty(k, v) }
                val status = c.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    val next = URI(at).resolve(c.getHeaderField("Location") ?: throw BadResponse("redirección sin destino")).toString()
                    val host = URI(next).host.orEmpty()
                    if (host != URI(url).host && Service.entries.none { it.host == host } && !host.endsWith(".githubusercontent.com") && !host.endsWith(".huggingface.co") && Sources.feedUrl(next) == null || !next.startsWith("https://")) throw BadResponse("redirección no permitida")
                    at = next
                    return@repeat
                }
                val out = ByteArrayOutputStream()
                (if (status in 200..299) c.inputStream else c.errorStream)?.use { s ->
                    val b = ByteArray(16_384)
                    while (true) { val n = s.read(b); if (n < 0) break; out.write(b, 0, n); if (out.size() > maxBytes) throw BadResponse("la respuesta es demasiado grande") }
                }
                return@runInterruptible Reply(status, c.headerFields.filterKeys { it != null }.mapValues { it.value.joinToString(", ") }, out.toString("UTF-8"))
            } finally { c.disconnect() }
        }
        throw BadResponse("demasiadas redirecciones")
    }
}

/** Lee trozos de una APK publicada, sin guardarla. Solo de GitHub y F-Droid, y como mucho [MAX] en total. */
class ApkProbe(private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }) {
    suspend fun read(url: String, size: Long): ApkInfo {
        val (final, total) = locate(url)
        if (size > 0 && total != size) throw BadResponse("el archivo cambió de tamaño desde que se publicó")
        var used = 0L
        return ApkReader.read(total) { from, to -> used += to - from + 1; if (used > MAX) throw BadResponse("habría que descargar demasiado"); piece(final, from, to) }
    }

    /** Sigue las redirecciones hasta el archivo real y averigua cuánto ocupa. */
    private suspend fun locate(url: String): Pair<String, Long> = runInterruptible(Dispatchers.IO) {
        var at = url
        repeat(5) {
            allowed(at)
            val c = connect(at, "bytes=0-0")
            try {
                when (c.responseCode) {
                    206 -> return@runInterruptible at to (c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: throw BadResponse("el servidor no dice cuánto ocupa el archivo"))
                    301, 302, 303, 307, 308 -> at = URI(at).resolve(c.getHeaderField("Location") ?: throw BadResponse("redirección sin destino")).toString()
                    200 -> throw BadResponse("el servidor no permite leer por partes")
                    else -> throw BadResponse("el servidor respondió ${c.responseCode}")
                }
            } finally { c.disconnect() }
        }
        throw BadResponse("demasiadas redirecciones")
    }

    private suspend fun piece(url: String, from: Long, to: Long): ByteArray = runInterruptible(Dispatchers.IO) {
        val c = connect(url, "bytes=$from-$to")
        try { if (c.responseCode != 206) throw BadResponse("el servidor respondió ${c.responseCode}"); c.inputStream.use { it.readNBytes((to - from + 1).toInt()) } } finally { c.disconnect() }
    }

    private fun connect(url: String, range: String) = open(url).apply { connectTimeout = 12_000; readTimeout = 25_000; instanceFollowRedirects = false; setRequestProperty("Range", range); setRequestProperty("User-Agent", "NEXUS-OS (asistente personal para Android)"); setRequestProperty("Accept-Encoding", "identity") }
    private fun allowed(url: String) { val h = URI(url).host.orEmpty(); if (!url.startsWith("https://") || h != "github.com" && !h.endsWith(".githubusercontent.com") && h != "f-droid.org") throw BadResponse("esa dirección no es de GitHub ni de F-Droid") }
    private companion object { const val MAX = 8_000_000L }
}

class RadarStore(private val dao: RadarDao) : RadarMemory {
    override suspend fun load(key: String) = dao.state(key)?.value
    override suspend fun save(key: String, value: String) = dao.save(RadarSyncState(key, value, System.currentTimeMillis()))
    override suspend fun used(service: Service, status: Int, ms: Long) = dao.insert(RadarUsage(at = System.currentTimeMillis(), service = service.name, status = status, ms = ms))
}

class Network(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    fun online() = manager.activeNetwork?.let(manager::getNetworkCapabilities)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    /** Datos móviles o una Wi-Fi limitada. */
    fun metered() = manager.isActiveNetworkMetered
}
