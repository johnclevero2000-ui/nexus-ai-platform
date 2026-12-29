package com.nexus.os

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import com.nexus.os.research.SearchOutcome
import com.nexus.os.research.WebSearch

class NexusTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application = super.newApplication(cl, TestApp::class.java.name, context)
}

/** La aplicación real, conectada a un proveedor simulado en lugar de a OpenUncensored. */
class TestApp : NexusApp() {
    override fun createGraph() = AppGraph(this, provider.url, localPages = true, search = { session, query -> fakeSearch?.invoke(query) ?: WebSearch().search(session, query) })
    companion object {
        val provider by lazy { FakeProvider() }
        /** Null: se usan los buscadores reales. */
        @Volatile var fakeSearch: ((String) -> SearchOutcome)? = null
    }
}
