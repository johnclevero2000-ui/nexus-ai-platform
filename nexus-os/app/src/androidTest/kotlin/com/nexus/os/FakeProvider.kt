package com.nexus.os

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Servidor HTTP mínimo con el mismo formato que OpenUncensored. */
class FakeProvider : AutoCloseable {
    private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    val site = "http://127.0.0.1:${socket.localPort}"
    val url = "$site/v1"
    /** Páginas web de mentira: ruta → HTML. */
    val pages = java.util.concurrent.ConcurrentHashMap<String, String>()
    val chats = CopyOnWriteArrayList<String>()
    @Volatile var status = 200
    /** Falso: responde sin decir tokens ni coste, como haría un proveedor que corta el final. */
    @Volatile var usage = true
    @Volatile var catalog = CATALOG
    @Volatile var rankings = "{\"models\":[]}"
    @Volatile var answer: (String) -> String = { "respuesta de prueba" }
    /** Respuesta en vivo completa, para pedir herramientas. Null: se usa [answer]. */
    @Volatile var live: ((String) -> String?)? = null

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { s.use(::serve) } }
            }
        }
    }

    private fun serve(s: Socket) {
        val input = s.getInputStream().buffered()
        fun line(): String {
            val b = ByteArrayOutputStream()
            while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.write(c) }
            return b.toString("UTF-8")
        }
        val request = line()
        var length = 0
        while (true) { val h = line(); if (h.isEmpty()) break; if (h.startsWith("content-length:", true)) length = h.substringAfter(':').trim().toInt() }
        val raw = ByteArray(length)
        var n = 0
        while (n < length) { val r = input.read(raw, n, length - n); if (r < 0) break; n += r }
        val body = raw.decodeToString()
        val (code, out) = when {
            pages.containsKey(request.split(' ').getOrNull(1)) -> 200 to pages.getValue(request.split(' ')[1])
            "/favicon" in request -> 404 to ""
            // Una página de error con mucho texto: no debe acabar como fuente.
            request.startsWith("GET /p/") -> 404 to "<html><title>No encontrada</title><body><article>${"<p>Esta página no existe, visita nuestras ofertas del mes.</p>".repeat(20)}</article></body></html>"
            "/api/rankings" in request -> 200 to rankings
            "/models" in request -> 200 to catalog
            "/credits" in request -> status to """{"object":"credits","data":{"remaining_usd":4.18}}"""
            status != 200 -> { chats += body; status to """{"error":{"code":"x","message":"y"}}""" }
            else -> {
                chats += body
                live?.invoke(body)?.let { 200 to it } ?: run {
                println("PROVEEDOR recibe: " + body.takeLast(900))
                val text = runCatching { answer(body) }.getOrElse { println("PROVEEDOR falla: $it"); throw it }.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                200 to "data: {\"choices\":[{\"delta\":{\"content\":\"$text\"},\"finish_reason\":\"stop\"}]}\n\n" +
                    (if (usage) "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":20,\"cost\":0.0005}}\n\n" else "") + "data: [DONE]\n\n"
            } }
        }
        val bytes = out.toByteArray()
        s.getOutputStream().apply {
            write("HTTP/1.1 $code X\r\nContent-Type: ${if (request.startsWith("GET /p/")) "text/html; charset=utf-8" else "application/json"}\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes); flush()
        }
    }

    override fun close() = socket.close()

    companion object {
        /** «viejo» es el más barato y malo; «barato» cumple; «mayor» es mejor; «lujo» pasa del techo de precio. */
        const val SEVERAL = """{"data":[
{"id":"viejo","modality":"text","context_length":100000,"available":true,"pricing":{"prompt":"0.00000004","completion":"0.00000005"},"providers":[]},
{"id":"economico","modality":"text","context_length":100000,"available":true,"pricing":{"prompt":"0.00000011","completion":"0.00000045"},"providers":[]},
{"id":"mayor","modality":"text","context_length":100000,"available":true,"pricing":{"prompt":"0.00000033","completion":"0.00000132"},"providers":[]},
{"id":"lujo","modality":"text","context_length":100000,"available":true,"pricing":{"prompt":"0.00003","completion":"0.00005"},"providers":[]}]}"""
        const val RANKED = """{"weights":{},"models":[{"id":"viejo","intelligence":12},{"id":"economico","intelligence":49.1},{"id":"mayor","intelligence":52.9},{"id":"lujo","intelligence":90},{"id":"sin","score":56}]}"""
        const val CATALOG = """{"data":[{"id":"barato","modality":"text","input_modalities":["text","image"],"context_length":100000,"available":true,"pricing":{"prompt":"0.000001","completion":"0.000002"},"providers":[]}]}"""
    }
}
