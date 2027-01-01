package com.nexus.os.research

import android.net.Uri
import com.nexus.os.core.research.Hit
import com.nexus.os.core.research.SearchLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.HttpURLConnection
import java.net.URL

data class SearchOutcome(val hits: List<Hit>, val engine: String)

fun interface SearchProvider {
    suspend fun search(session: WebReader.Session, query: String): SearchOutcome
}

/**
 * Busca como lo haría una persona en el navegador, sin clave ni coste. Si un buscador pide verificar que no eres un robot, NEXUS no intenta
 * resolverlo: pasa al siguiente. Wikipedia siempre se consulta por su servicio público y es el último recurso.
 */
class WebSearch : SearchProvider {
    /** Si no da resultados se descansa un rato, no para siempre: pudo ser una búsqueda rara o un corte. */
    private var skipUntil = 0L

    override suspend fun search(session: WebReader.Session, query: String): SearchOutcome {
        val used = mutableListOf<String>()
        val hits = mutableListOf<Hit>()
        if (System.currentTimeMillis() > skipUntil) {
            val found = page(session, "https://html.duckduckgo.com/html/?kl=pe-es&q=" + Uri.encode(query), DUCK)
            if (found.isEmpty()) skipUntil = System.currentTimeMillis() + 600_000 else { hits += found; used += "DuckDuckGo" }
        }
        if (hits.isEmpty()) page(session, "https://www.bing.com/search?setlang=es&q=" + Uri.encode(query), BING).let { if (it.isNotEmpty()) { hits += it; used += "Bing" } }
        wikipedia(query).let { if (it.isNotEmpty()) { hits += it; used += "Wikipedia" } }
        return SearchOutcome(hits, used.joinToString(" y "))
    }

    private suspend fun page(session: WebReader.Session, url: String, script: String): List<Hit> {
        if (session.open(url) != null) return emptyList()
        return (session.eval(script) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
            fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            SearchLinks.unwrap(str("h"))?.let { Hit(str("t"), it, str("s")) }
        }.filter { it.title.isNotEmpty() }.take(12)
    }

    private suspend fun wikipedia(query: String): List<Hit> = withContext(Dispatchers.IO) {
        try {
            val c = URL("https://es.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=2&srsearch=" + Uri.encode(query)).openConnection() as HttpURLConnection
            c.connectTimeout = 8_000; c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", "NEXUS-OS/0.8 (asistente personal para Android)")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            (Json.parseToJsonElement(body).jsonObject["query"]?.jsonObject?.get("search") as? JsonArray).orEmpty().mapNotNull { e ->
                (e.jsonObject["title"] as? JsonPrimitive)?.contentOrNull?.let { Hit("$it - Wikipedia", "https://es.wikipedia.org/wiki/" + Uri.encode(it.replace(' ', '_'))) }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }

    private companion object {
        val DUCK = "(function(){return JSON.stringify([].slice.call(document.querySelectorAll('.result:not(.result--ad)')).map(function(r){var a=r.querySelector('a.result__a'),s=r.querySelector('.result__snippet');" +
            "return a?{t:a.innerText,h:a.getAttribute('href')||'',s:s?s.innerText:''}:{t:'',h:''};}))})()"
        val BING = "(function(){return JSON.stringify([].slice.call(document.querySelectorAll('li.b_algo')).map(function(r){var a=r.querySelector('h2 a'),s=r.querySelector('.b_caption p');" +
            "return a?{t:a.innerText,h:a.href||'',s:s?s.innerText:''}:{t:'',h:''};}))})()"
    }
}
