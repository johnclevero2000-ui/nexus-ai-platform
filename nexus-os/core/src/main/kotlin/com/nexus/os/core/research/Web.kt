package com.nexus.os.core.research

import com.nexus.os.core.util.fold
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

data class Hit(val title: String, val url: String, val snippet: String = "")

/** Qué direcciones puede abrir NEXUS por su cuenta: solo páginas públicas con HTTPS, nunca la red de casa ni el propio teléfono. */
object WebSafety {
    private val PRIVATE_NAMES = listOf(".local", ".localhost", ".internal", ".lan", ".home", ".home.arpa", ".intranet", ".corp", ".test", ".example", ".invalid", ".onion")
    private val NOT_PAGES = Regex("\\.(pdf|docx?|xlsx?|pptx?|zip|rar|7z|apk|exe|dmg|iso|mp[34]|avi|mov|webm|jpe?g|png|gif|webp|svg|csv|xml|json)$")

    /** Dirección normalizada, o null si no se debe abrir. */
    fun clean(raw: String): String? {
        val text = raw.trim().replace(" ", "%20")
        val u = runCatching { URI(if (text.startsWith("//")) "https:$text" else text) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase()
        if (scheme != "https" && scheme != "http" || u.userInfo != null) return null
        if (u.port !in setOf(-1, 80, 443)) return null
        val host = u.host?.lowercase()?.trimEnd('.') ?: return null
        val ip = host.startsWith("[") || host.all { it.isDigit() || it == '.' } || Regex("(0x[0-9a-f]+\\.?)+").matches(host)
        if (ip || '.' !in host || PRIVATE_NAMES.any { host.endsWith(it) }) return null
        if (NOT_PAGES.containsMatchIn(u.rawPath.orEmpty().lowercase())) return null
        return "https://$host${u.rawPath.orEmpty().ifEmpty { "/" }}" + (u.rawQuery?.let { "?$it" } ?: "")
    }

    fun domain(url: String): String = runCatching { URI(url).host.lowercase().removePrefix("www.").removePrefix("m.") }.getOrDefault(url)
}

/** Los buscadores envuelven sus enlaces para contar clics: se recupera la dirección real y se descartan anuncios. */
object SearchLinks {
    fun unwrap(href: String): String? {
        val full = if (href.startsWith("//")) "https:$href" else href
        val u = runCatching { URI(full.replace(" ", "%20")) }.getOrNull() ?: return null
        val host = u.host?.lowercase().orEmpty()
        val query = u.rawQuery.orEmpty().split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        return when {
            host.endsWith("duckduckgo.com") -> if (u.path.startsWith("/l/")) query["uddg"]?.let { URLDecoder.decode(it, "UTF-8") }?.takeUnless { "duckduckgo.com/y.js" in it } else null
            host.endsWith("bing.com") -> query["u"]?.takeIf { it.startsWith("a1") }?.let { b ->
                val body = b.drop(2)
                runCatching { String(Base64.getUrlDecoder().decode(body + "=".repeat((4 - body.length % 4) % 4))) }.getOrNull()
            }
            else -> full
        }?.let(WebSafety::clean)
    }
}

object SourcePicker {
    /** Exigen cuenta, son solo vídeo o apenas tienen texto. */
    private val POOR = listOf(
        "facebook.com", "instagram.com", "tiktok.com", "x.com", "twitter.com", "pinterest.", "youtube.com", "youtu.be", "linkedin.com", "quora.com",
        "scribd.com", "slideshare.net", "amazon.", "mercadolibre.", "aliexpress.", "temu.com", "spotify.com", "netflix.com", "play.google.com", "apps.apple.com",
    )
    private val TRUSTED = Regex("(\\.gob\\.|\\.gov|\\.edu|\\.ac\\.|\\.int$|wikipedia\\.org$|(^|\\.)(who|un|worldbank|cepal|unesco|paho)\\.(int|org)$)")

    /** Reparte entre búsquedas y sitios para no depender de una sola voz; a igualdad, primero las fuentes institucionales. */
    fun pick(searches: List<List<Hit>>, limit: Int, perDomain: Int = 2, exclude: Set<String> = emptySet()): List<Hit> {
        val seen = exclude.map(::key).toMutableSet()
        val domains = mutableMapOf<String, Int>()
        val candidates = searches.flatMapIndexed { q, hits -> hits.mapIndexed { rank, h -> Triple(rank * 10 + q - if (TRUSTED.containsMatchIn(WebSafety.domain(h.url))) 15 else 0, q, h) } }
            .sortedBy { it.first }.map { it.third }
        return candidates.filter { h ->
            val d = WebSafety.domain(h.url)
            if (POOR.any { p -> d == p || d.endsWith(".$p") || p.endsWith(".") && (d.startsWith(p) || ".$p" in d) }) return@filter false
            if ((domains[d] ?: 0) >= perDomain || !seen.add(key(h.url))) return@filter false
            domains.merge(d, 1, Int::plus)
            true
        }.take(limit)
    }

    private fun key(url: String) = WebSafety.domain(url) + url.substringAfter("://").substringAfter('/', "").substringBefore('#').substringBefore('?').trimEnd('/').fold()
}
