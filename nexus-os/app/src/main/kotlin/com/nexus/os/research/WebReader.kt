package com.nexus.os.research

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import com.nexus.os.core.research.WebSafety
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayInputStream
import java.net.InetAddress

data class PageText(val title: String, val url: String, val text: String)

/**
 * Lee páginas públicas con el navegador del sistema, sin sesión del usuario: no comparte cookies con Chrome y borra las suyas al terminar.
 * No carga imágenes, no acepta descargas, no da acceso a archivos, ubicación ni a la red de casa, y las páginas no pueden llamar a NEXUS.
 * [allowLocal] solo lo activan las pruebas.
 */
class WebReader(private val context: Context, private val allowLocal: Boolean = false) {
    suspend fun <T> session(block: suspend Session.() -> T): T {
        val s = withContext(Dispatchers.Main) { Session() }
        return try { s.block() } finally { withContext(NonCancellable + Dispatchers.Main) { s.close() } }
    }

    private fun local(url: String) = allowLocal && url.startsWith("http://127.0.0.1:")
    private fun allowed(url: String): String? = if (local(url)) url else WebSafety.clean(url)

    /** Un nombre público también puede apuntar a una dirección privada. */
    private suspend fun publicHost(url: String): Boolean = local(url) || withContext(Dispatchers.IO) {
        runCatching { InetAddress.getAllByName(java.net.URI(url).host) }.getOrNull()?.let { all ->
            all.isNotEmpty() && all.none { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress || it.isMulticastAddress || (it.address.size == 16 && it.address[0].toInt() and 0xFE == 0xFC) }
        } ?: false
    }

    @SuppressLint("SetJavaScriptEnabled")
    inner class Session internal constructor() {
        private var finished: CompletableDeferred<String?> = CompletableDeferred()
        /** El aviso de fin de la página anterior puede llegar tarde: solo vale el de una página que ya empezó. */
        private var started = false
        private val web = WebView(context).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                setGeolocationEnabled(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                loadsImagesAutomatically = false
                blockNetworkImage = true
                mediaPlaybackRequiresUserGesture = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            setDownloadListener { _, _, _, _, _ -> finished.complete("es un archivo, no una página") }
            // Sin tamaño, las páginas creen que no hay pantalla y no colocan su texto.
            measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2200, View.MeasureSpec.EXACTLY))
            layout(0, 0, 1080, 2200)
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { started = true }
                override fun onPageFinished(view: WebView, url: String) { if (started && url != "about:blank") finished.complete(null) }
                override fun onReceivedError(view: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) finished.complete("no cargó (${e.description})") }
                override fun onReceivedHttpError(view: WebView, r: WebResourceRequest, e: WebResourceResponse) { if (r.isForMainFrame) finished.complete("el sitio respondió ${e.statusCode}") }
                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, e: SslError) { handler.cancel(); finished.complete("su certificado no es válido") }
                override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean = allowed(r.url.toString()) == null
                override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
                    val scheme = r.url.scheme
                    if (scheme == "data" || scheme == "blob") return null
                    // Tampoco lo que pida la página por detrás puede llegar a la red de casa.
                    val host = r.url.host.orEmpty()
                    val ok = local(r.url.toString()) || WebSafety.clean("https://$host/") != null
                    return if (ok) null else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
            }
        }

        /** Null si cargó; si no, el motivo. */
        suspend fun open(raw: String): String? {
            val url = allowed(raw) ?: return "la dirección no es una página pública"
            if (!publicHost(url)) return "no se encontró el sitio"
            return withContext(Dispatchers.Main) {
                finished = CompletableDeferred()
                web.stopLoading()
                started = false
                web.loadUrl(url)
                val done = withTimeoutOrNull(TIMEOUT) { finished.await() ?: "" }
                // Una página lenta puede tener ya su texto aunque siga cargando anuncios.
                if (done == null) web.stopLoading()
                if (done.isNullOrEmpty()) { delay(600); null } else done
            }
        }

        suspend fun eval(script: String): JsonElement? = withContext(Dispatchers.Main) {
            val out = CompletableDeferred<String?>()
            web.evaluateJavascript(script) { out.complete(it) }
            val raw = withTimeoutOrNull(5_000) { out.await() } ?: return@withContext null
            runCatching { (Json.parseToJsonElement(raw) as? JsonPrimitive)?.contentOrNull?.let(Json::parseToJsonElement) }.getOrNull()
        }

        suspend fun read(url: String): Result<PageText> {
            open(url)?.let { return Result.failure(IllegalStateException(it)) }
            val o = runCatching { eval(EXTRACT)?.jsonObject }.getOrNull() ?: return Result.failure(IllegalStateException("no se pudo leer"))
            fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (str("check") == "true" && str("text").length < 1_500) return Result.failure(IllegalStateException("pide verificar que eres una persona"))
            return Result.success(PageText(str("title").trim().ifEmpty { WebSafety.domain(url) }, allowed(str("url")) ?: url, str("text")))
        }

        internal fun close() {
            web.stopLoading()
            web.destroy()
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
        }
    }

    private companion object {
        const val TIMEOUT = 15_000L

        /** Texto visible del artículo; si no hay uno claro, el de toda la página. */
        val EXTRACT = """
            (function(){
              var b=document.body; if(!b) return JSON.stringify({title:'',url:location.href,text:''});
              var all=b.innerText||'', best='';
              document.querySelectorAll('article,main,[role=main],#mw-content-text,#content,.entry-content,.post-content').forEach(function(e){
                var t=e.innerText||''; if(t.length>best.length) best=t;
              });
              var text=(best.length>600 && best.length>all.length*0.25)?best:all;
              var check=!!document.querySelector('iframe[src*="recaptcha"],iframe[src*="hcaptcha"],iframe[src*="challenges.cloudflare"],#challenge-form');
              return JSON.stringify({title:(document.title||'').slice(0,200),url:location.href,text:text.slice(0,60000),check:String(check)});
            })()
        """.trimIndent()
    }
}
