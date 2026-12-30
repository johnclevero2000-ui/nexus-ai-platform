package com.nexus.os.radar

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
