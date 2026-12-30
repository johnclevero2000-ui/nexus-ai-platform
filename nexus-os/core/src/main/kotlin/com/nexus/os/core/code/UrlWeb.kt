package com.nexus.os.core.code

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URI
import java.net.URL

/** Habla solo con GitHub y con los almacenes a los que GitHub redirige. El permiso viaja únicamente al servidor al que se llamó. */
class UrlWeb : Web {
    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, max: Long): WebReply = runInterruptible(Dispatchers.IO) {
        var at = url; var verb = method; var data = body
        repeat(6) {
            val host = URI(at).host.orEmpty(); if (!at.startsWith("https://") || !allowed(host)) throw IOException("NEXUS no habla con $host desde aquí")
            val c = URL(at).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000; c.readTimeout = 60_000; c.instanceFollowRedirects = false
                // Android admite PATCH; Java de escritorio no, y GitHub acepta esta otra forma de pedirlo.
                try { c.requestMethod = verb } catch (e: ProtocolException) { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", verb) }
                val home = host == URI(url).host
                headers.forEach { (k, v) -> if (home || k == "User-Agent") c.setRequestProperty(k, v) }
                if (data != null) { c.doOutput = true; c.setFixedLengthStreamingMode(data!!.size); c.outputStream.use { it.write(data) } }
                val status = c.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) { at = URI(at).resolve(c.getHeaderField("Location") ?: throw IOException("GitHub redirigió sin destino")).toString(); if (status < 307) { verb = "GET"; data = null }; return@repeat }
                if (c.contentLengthLong > max) throw IOException("La descarga pesa ${c.contentLengthLong / 1_048_576} MB: más de lo permitido (${max / 1_048_576} MB)")
                val out = ByteArrayOutputStream()
                (if (status in 200..299) c.inputStream else c.errorStream)?.use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; out.write(b, 0, n); if (out.size() > max) throw IOException("La descarga supera los ${max / 1_048_576} MB permitidos") } }
                return@runInterruptible WebReply(status, c.headerFields.filterKeys { it != null }.mapValues { it.value.joinToString(", ") }, out.toByteArray())
            } finally { c.disconnect() }
        }
        throw IOException("Demasiadas redirecciones")
    }

    companion object {
        private val HOSTS = setOf("api.github.com", "github.com", "codeload.github.com")
        fun allowed(host: String) = host in HOSTS || host.endsWith(".githubusercontent.com") || Regex("^[a-z0-9]+\\.blob\\.core\\.windows\\.net$").matches(host)
    }
}
