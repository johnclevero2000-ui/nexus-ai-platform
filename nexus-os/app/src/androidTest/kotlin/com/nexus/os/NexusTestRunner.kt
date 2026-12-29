package com.nexus.os

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

class NexusTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application = super.newApplication(cl, TestApp::class.java.name, context)
}

/** La aplicación real, conectada a un proveedor simulado en lugar de a OpenUncensored. */
class TestApp : NexusApp() {
    override fun createGraph() = AppGraph(this, provider.url)
    companion object { val provider by lazy { FakeProvider() } }
}
