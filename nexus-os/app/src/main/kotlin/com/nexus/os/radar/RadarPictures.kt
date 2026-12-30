package com.nexus.os.radar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.nexus.os.core.radar.SourceId
import com.nexus.os.data.RadarRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/** Avatares de los autores en GitHub, pequeños y guardados. No gastan cuota. Si no hay, se dibuja la inicial. */
class RadarPictures(context: Context, private val network: Network, private val settings: RadarSettingsStore) {
    private val folder = File(context.cacheDir, "avatares").apply { mkdirs() }
    private val ready = LruCache<String, Bitmap>(240)
    private val missing = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val few = Semaphore(3)

    private fun url(r: RadarRepository): String? = if (r.source == SourceId.GITHUB.name && Regex("[A-Za-z0-9-]{1,39}").matches(r.owner)) "https://github.com/${r.owner}.png?size=80" else null
    fun quick(r: RadarRepository): Bitmap? = url(r)?.let { ready.get(it) }

    suspend fun load(r: RadarRepository): Bitmap? {
        val url = url(r) ?: return null
        if (!settings.value.avatars) return null
        ready.get(url)?.let { return it }
        val file = File(folder, MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(40))
        return few.withPermit {
            try {
                runInterruptible(Dispatchers.IO) {
                    if (!file.exists()) {
                        if ((missing[url] ?: 0) > System.currentTimeMillis() - 3_600_000L || !network.online() || settings.value.wifiOnly && network.metered()) return@runInterruptible null
                        val bytes = fetch(url) ?: run { missing[url] = System.currentTimeMillis(); return@runInterruptible null }
                        file.writeBytes(bytes); trim()
                    }
                    BitmapFactory.decodeFile(file.path) ?: run { file.delete(); null }
                }?.also { ready.put(url, it) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { missing[url] = System.currentTimeMillis(); null }
        }
    }

    private fun fetch(url: String): ByteArray? {
        var at = url
        repeat(3) {
            val c = URL(at).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8_000; c.readTimeout = 10_000; c.instanceFollowRedirects = false
                when (c.responseCode) {
                    200 -> return if (c.contentType.orEmpty().startsWith("image/") && c.contentLengthLong < 300_000) c.inputStream.use { it.readNBytes(300_000) } else null
                    301, 302, 303, 307, 308 -> { at = URI(at).resolve(c.getHeaderField("Location") ?: return null).toString(); val h = URI(at).host.orEmpty(); if (!at.startsWith("https://") || h != "github.com" && !h.endsWith(".githubusercontent.com")) return null }
                    else -> return null
                }
            } finally { c.disconnect() }
        }
        return null
    }
    private fun trim() { folder.listFiles()?.takeIf { it.size > 600 }?.sortedBy { it.lastModified() }?.take(150)?.forEach { it.delete() } }
}
