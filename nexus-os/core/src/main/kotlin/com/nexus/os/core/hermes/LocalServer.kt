package com.nexus.os.core.hermes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.BufferedInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

class LocalRequest(val method: String, val path: String, val body: String)
/** Respuesta completa, o en vivo si [stream] no es null. */
class LocalReply(val status: Int, val body: String = "", val type: String = "application/json", val stream: (suspend (OutputStream) -> Unit)? = null)

/**
 * Puerta por la que el motor habla con NEXUS. Escucha solo en este teléfono y exige una clave que cambia en cada arranque. Rechaza a los navegadores:
 * una página web abierta en el teléfono también podría intentar llamar a esta dirección.
 */
class LocalServer(private val scope: CoroutineScope, private val token: String, /** Puerto que se intenta primero, para que un motor ya encendido nos siga encontrando. */ at: Int = 0, private val handle: suspend (LocalRequest) -> LocalReply) : AutoCloseable {
    init { require(token.length >= 32) { "La clave local es demasiado corta" } }
    private val socket = (if (at > 0) runCatching { ServerSocket(at, 32, InetAddress.getByName("127.0.0.1")) }.getOrNull() else null) ?: ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    private val room = Semaphore(12)
    private val loop: Job = scope.launch(Dispatchers.IO) {
        while (!socket.isClosed) { val s = try { socket.accept() } catch (_: IOException) { break }; launch { room.withPermit { runCatching { s.use { serve(it) } }.onFailure { if (it is CancellationException) throw it } } } }
    }

    private suspend fun serve(s: Socket) {
        s.soTimeout = 20_000
        val input = BufferedInputStream(s.getInputStream()); val out = s.getOutputStream()
        fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) b.append(c.toChar()); if (b.length > 8_192) throw IOException("cabecera enorme") }; return b.toString() }
        val first = line().split(' '); if (first.size < 2) return
        val headers = HashMap<String, String>(); while (true) { val h = line(); if (h.isEmpty()) break; if (headers.size > 80) return; headers[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim() }
        val host = headers["host"].orEmpty().substringBefore(':')
        if (host != "127.0.0.1" && host != "localhost" || headers.containsKey("origin") || headers.containsKey("sec-fetch-mode")) return send(out, LocalReply(403, "{\"error\":{\"message\":\"prohibido\"}}"))
        if (!same(headers["authorization"].orEmpty(), "Bearer $token")) return send(out, LocalReply(401, "{\"error\":{\"message\":\"clave local incorrecta\"}}"))
        if (headers["transfer-encoding"] != null) return send(out, LocalReply(411, "{}"))
        val size = headers["content-length"]?.toLongOrNull() ?: 0; if (size < 0 || size > MAX) return send(out, LocalReply(413, "{\"error\":{\"message\":\"demasiado grande\"}}"))
        if (headers["expect"].equals("100-continue", true)) out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
        val body = ByteArray(size.toInt()); var n = 0; while (n < body.size) { val r = input.read(body, n, body.size - n); if (r < 0) return; n += r }
        val reply = try { handle(LocalRequest(first[0], first[1].substringBefore('?'), body.decodeToString())) } catch (e: CancellationException) { throw e } catch (e: Exception) { LocalReply(500, "{\"error\":{\"message\":\"NEXUS no pudo atenderlo\"}}") }
        send(out, reply)
    }

    private suspend fun send(out: OutputStream, r: LocalReply) {
        val bytes = r.body.toByteArray(); val live = r.stream
        out.write(("HTTP/1.1 ${r.status} NEXUS\r\nContent-Type: ${r.type}\r\nConnection: close\r\nCache-Control: no-store\r\n" + (if (live == null) "Content-Length: ${bytes.size}\r\n" else "") + "\r\n").toByteArray())
        if (live == null) out.write(bytes) else live(out); out.flush()
    }

    override fun close() { runCatching { socket.close() }; loop.cancel() }

    companion object {
        private const val MAX = 8L * 1_048_576
        /** Tarda lo mismo acierte o no: así no se puede adivinar letra a letra. */
        private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}
