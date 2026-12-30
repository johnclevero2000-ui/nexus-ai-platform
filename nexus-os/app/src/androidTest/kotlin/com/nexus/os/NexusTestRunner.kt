package com.nexus.os

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import com.nexus.os.core.radar.Reply
import com.nexus.os.radar.UrlHttp
import com.nexus.os.research.SearchOutcome
import com.nexus.os.research.WebSearch

class NexusTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application = super.newApplication(cl, TestApp::class.java.name, context)
}

/** La aplicación real, conectada a un proveedor simulado en lugar de a OpenUncensored. */
class TestApp : NexusApp() {
    override fun createGraph() = AppGraph(this, provider.url, localPages = true, search = { session, query -> fakeSearch?.invoke(query) ?: WebSearch().search(session, query) },
        codeWeb = com.nexus.os.core.code.Web { m, u, h, b, max -> fakeGitHub?.invoke(m, u, h, b) ?: com.nexus.os.core.code.UrlWeb().send(m, u, h, b, max) },
        radarHttp = { url, headers, max -> fakeRadar?.invoke(url, headers) ?: UrlHttp().get(url, headers, max) })
    override val radarInBackground = false
    companion object {
        /** Null: CODE habla con el GitHub real. */
        @Volatile var fakeGitHub: ((String, String, Map<String, String>, ByteArray?) -> com.nexus.os.core.code.WebReply)? = null
        val provider by lazy { FakeProvider() }
        /** Null: el radar habla con los servicios reales. */
        @Volatile var fakeRadar: ((String, Map<String, String>) -> Reply)? = null
        /** Null: se usan los buscadores reales. */
        @Volatile var fakeSearch: ((String) -> SearchOutcome)? = null
    }
}
