package com.nexus.os.core.radar

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.Inflater

/** Lo que dice una APK de sí misma. [signer] es el certificado que lleva dentro: identifica al firmante, no demuestra que sea de fiar. */
data class ApkInfo(
    val packageName: String, val versionName: String, val versionCode: Long?, val minSdk: Int?, val targetSdk: Int?, val abis: List<String>, val permissions: List<String>, val signer: String, val signerName: String, val scheme: String, val size: Long, val files: Int, /** Bytes que hizo falta pedir. */ val read: Long = 0,
) {
    val signerText get() = if (signer.isEmpty()) "" else signer.chunked(2).joinToString(":").uppercase()
}

/**
 * Lee una APK sin descargarla: una APK es un ZIP y su índice está al final, así que bastan unos trozos. Nada se guarda ni se ejecuta.
 */
object ApkReader {
    private const val TAIL = 96 * 1024
    private const val MAX_INDEX = 6_000_000
    private const val MAX_MANIFEST = 2_000_000

    /** [fetch] devuelve los bytes desde el primero hasta el último, ambos incluidos. */
    suspend fun read(size: Long, fetch: suspend (Long, Long) -> ByteArray): ApkInfo {
        if (size < 22) throw BadResponse("el archivo está vacío")
        var used = 0L
        suspend fun get(from: Long, to: Long): ByteArray { if (from < 0 || to >= size || to < from) throw BadResponse("la APK está mal formada"); return fetch(from, to).also { used += it.size; if (it.size.toLong() != to - from + 1) throw BadResponse("el servidor no envió el trozo pedido") } }
        val start = (size - TAIL).coerceAtLeast(0)
        val tail = get(start, size - 1)
        val end = (tail.size - 22 downTo 0).firstOrNull { tail.int(it) == 0x06054b50 && it + 22 + tail.short(it + 20) == tail.size } ?: throw BadResponse("no es una APK válida")
        val length = tail.int(end + 12).toLong() and 0xffffffffL; val offset = tail.int(end + 16).toLong() and 0xffffffffL
        if (length > MAX_INDEX || offset + length > size) throw BadResponse("la APK tiene un índice que no puedo leer")
        // El bloque de firma va justo antes del índice: se piden juntos.
        val before = (offset - 24).coerceAtLeast(0)
        val index = if (before >= start) tail.copyOfRange((before - start).toInt(), (offset - start + length).toInt()) else get(before, offset + length - 1)
        val head = (offset - before).toInt()
        val entries = entries(index, head)
        val manifest = entries.firstOrNull { it.name == "AndroidManifest.xml" }?.let { e ->
            if (e.packed > MAX_MANIFEST || e.full > 4 * MAX_MANIFEST) null
            else { val local = get(e.offset, minOf(size - 1, e.offset + 30 + e.name.length + 1_024 + e.packed)); val from = 30 + local.short(26) + local.short(28); if (from + e.packed > local.size) null else unpack(local.copyOfRange(from, from + e.packed.toInt()), e) }
        } ?: throw BadResponse("la APK no tiene un manifiesto legible")
        val (cert, scheme) = if (head == 24 && String(index, 8, 16, Charsets.US_ASCII) == "APK Sig Block 42") {
            val block = ByteBuffer.wrap(index, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
            if (block in 24..3_000_000 && offset - block - 8 >= 0) certificate((offset - block).let { from -> if (from >= start) tail.copyOfRange((from - start).toInt(), (offset - 24 - start).toInt()) else get(from, offset - 25) }) else null to ""
        } else null to if (entries.any { it.name.startsWith("META-INF/") && Regex("\\.(?:RSA|DSA|EC)$").containsMatchIn(it.name) }) "v1" else ""
        val x = Axml.parse(manifest)
        return ApkInfo(x.packageName, x.versionName, x.versionCode, x.minSdk, x.targetSdk, entries.mapNotNull { Regex("^lib/([^/]+)/[^/]+\\.so$").find(it.name)?.groupValues?.get(1) }.distinct().sorted(), x.permissions,
            cert?.let { MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) } }.orEmpty(), cert?.let(::subject).orEmpty(), scheme, size, entries.size, used)
    }

    private class Entry(val name: String, val method: Int, val packed: Long, val full: Long, val offset: Long)
    private fun entries(b: ByteArray, from: Int): List<Entry> = buildList {
        var i = from
        while (i + 46 <= b.size && b.int(i) == 0x02014b50 && size < 100_000) {
            val n = b.short(i + 28)
            if (i + 46 + n > b.size) break
            add(Entry(String(b, i + 46, n, Charsets.UTF_8), b.short(i + 10), b.uint(i + 20), b.uint(i + 24), b.uint(i + 42)))
            i += 46 + n + b.short(i + 30) + b.short(i + 32)
        }
    }
    private fun unpack(b: ByteArray, e: Entry): ByteArray? = if (e.method == 0) b else Inflater(true).run { try { setInput(b); val out = ByteArray(e.full.toInt()); var n = 0; while (n < out.size) { val x = inflate(out, n, out.size - n); if (x == 0 && (finished() || needsInput())) break; n += x }; out.takeIf { n == out.size } } catch (x: java.util.zip.DataFormatException) { null } finally { end() } }

    /** El primer certificado del bloque de firma, con preferencia por el esquema más nuevo. */
    private fun certificate(pairs: ByteArray): Pair<ByteArray?, String> {
        val found = mutableMapOf<Int, ByteArray>()
        val b = ByteBuffer.wrap(pairs).order(ByteOrder.LITTLE_ENDIAN)
        while (b.remaining() >= 12) { val n = b.long; if (n < 4 || n > b.remaining()) break; val id = b.int; val v = ByteArray((n - 4).toInt()); b.get(v); if (id in SCHEMES) found[id] = v }
        for ((id, name) in SCHEMES) { val v = found[id] ?: continue; val c = runCatching {
            fun slice(x: ByteBuffer): ByteBuffer { val n = x.int; require(n in 0..x.remaining()); val s = x.slice().order(ByteOrder.LITTLE_ENDIAN); s.limit(n); x.position(x.position() + n); return s }
            val signer = slice(slice(ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN))); val data = slice(signer); slice(data); val cert = slice(slice(data)); ByteArray(cert.remaining()).also { cert.get(it) }
        }.getOrNull(); if (c != null && c.isNotEmpty()) return c to name }
        return null to ""
    }
    private val SCHEMES = linkedMapOf(0x1b93ad61 to "v3.1", 0xf05368c0.toInt() to "v3", 0x7109871a to "v2")
    private fun subject(der: ByteArray): String = runCatching { (CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate).subjectX500Principal.name }.getOrNull()?.let { n -> Regex("(?:CN|O)=([^,]+)").find(n)?.groupValues?.get(1) ?: n }?.take(80).orEmpty()

    private fun ByteArray.short(i: Int) = (this[i].toInt() and 0xff) or ((this[i + 1].toInt() and 0xff) shl 8)
    private fun ByteArray.int(i: Int) = short(i) or (short(i + 2) shl 16)
    private fun ByteArray.uint(i: Int) = int(i).toLong() and 0xffffffffL
}

/** El XML binario de Android: solo lo que hace falta del manifiesto. */
object Axml {
    data class Manifest(val packageName: String, val versionName: String, val versionCode: Long?, val minSdk: Int?, val targetSdk: Int?, val permissions: List<String>)

    fun parse(raw: ByteArray): Manifest {
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        if (raw.size < 8 || b.getShort(0).toInt() != 3) throw BadResponse("el manifiesto no se entiende")
        var strings = emptyList<String>(); var ids = IntArray(0)
        var pkg = ""; var name = ""; var code: Long? = null; var min: Int? = null; var target: Int? = null; val permissions = linkedSetOf<String>()
        var i = 8
        while (i + 8 <= raw.size) {
            val type = b.getShort(i).toInt() and 0xffff; val size = b.getInt(i + 4)
            if (size < 8 || i + size > raw.size) break
            when (type) {
                0x0001 -> strings = pool(b, i)
                0x0180 -> ids = IntArray((size - 8) / 4) { b.getInt(i + 8 + it * 4) }
                0x0102 -> {
                    val tag = strings.getOrNull(b.getInt(i + 20)).orEmpty()
                    val first = i + 16 + (b.getShort(i + 24).toInt() and 0xffff); val step = b.getShort(i + 26).toInt() and 0xffff; val n = b.getShort(i + 28).toInt() and 0xffff
                    if (step >= 20) for (a in 0 until n) {
                        val at = first + a * step
                        if (at + 20 > i + size) break
                        val nameAt = b.getInt(at + 4); val key = ids.getOrNull(nameAt) ?: 0; val label = strings.getOrNull(nameAt).orEmpty()
                        val kind = b.get(at + 15).toInt() and 0xff; val data = b.getInt(at + 16)
                        val text = if (kind == 3) strings.getOrNull(data).orEmpty() else strings.getOrNull(b.getInt(at + 8)).orEmpty()
                        val number = if (kind in 0x10..0x1f) data else text.toIntOrNull()
                        when {
                            tag == "manifest" && label == "package" -> pkg = text
                            tag == "manifest" && key == 0x0101021c -> name = text
                            tag == "manifest" && key == 0x0101021b -> code = number?.toLong()?.and(0xffffffffL)
                            tag == "uses-sdk" && key == 0x0101020c -> min = number
                            tag == "uses-sdk" && key == 0x01010270 -> target = number
                            tag.startsWith("uses-permission") && key == 0x01010003 && text.startsWith("android.permission.") -> permissions += text.removePrefix("android.permission.")
                            tag == "service" && key == 0x01010006 && text.startsWith("android.permission.BIND_") -> permissions += text.removePrefix("android.permission.")
                        }
                    }
                }
            }
            i += size
        }
        // Sin uses-sdk, Android supone la versión 1.
        return Manifest(pkg, name, code, min ?: 1, target, permissions.toList())
    }

    private fun pool(b: ByteBuffer, at: Int): List<String> {
        val n = b.getInt(at + 8).coerceIn(0, 100_000); val utf8 = b.getInt(at + 16) and 0x100 != 0; val start = at + b.getInt(at + 20)
        return (0 until n).map { k -> runCatching {
            var p = start + b.getInt(at + 28 + k * 4)
            if (utf8) {
                fun len(): Int { val x = b.get(p++).toInt() and 0xff; return if (x and 0x80 != 0) ((x and 0x7f) shl 8) or (b.get(p++).toInt() and 0xff) else x }
                len(); val bytes = len(); String(b.array(), p, bytes, Charsets.UTF_8)
            } else {
                var c = b.getShort(p).toInt() and 0xffff; p += 2
                if (c and 0x8000 != 0) { c = ((c and 0x7fff) shl 16) or (b.getShort(p).toInt() and 0xffff); p += 2 }
                String(b.array(), p, c * 2, Charsets.UTF_16LE)
            }
        }.getOrDefault("") }
    }
}

/** En qué punto está la APK de un proyecto. Que la mencione no significa que exista, y que exista no significa que sea segura. */
enum class ApkState(val label: String) {
    AVAILABLE("APK disponible"), PRERELEASE("APK solo en versión preliminar"), OTHER_ARCH("APK para otra arquitectura"), NONE("Sin APK: revisé sus publicaciones"), MENTIONED("Menciona una APK, sin comprobar"), UNCHECKED("Publicaciones sin revisar");
    companion object {
        private val WORD = Regex("(?<![a-z0-9])apks?(?![a-z0-9])")
        fun of(p: Project, releases: List<Release>?): ApkState {
            if (releases == null) return if (p.source == SourceId.FDROID) AVAILABLE else if (WORD.containsMatchIn(p.text)) MENTIONED else UNCHECKED
            val with = releases.filter { it.apks.isNotEmpty() }
            return when { with.isEmpty() -> if (p.source == SourceId.FDROID) AVAILABLE else NONE; with.none { r -> r.apks.any { it.fitsArm64 } } -> OTHER_ARCH; with.all { it.prerelease } -> PRERELEASE; else -> AVAILABLE }
        }
    }
}
