package com.nexus.os

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.enableEdgeToEdge
import com.nexus.os.ui.NexusRoot
import com.nexus.os.ui.NexusTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Al girar la pantalla Android repite el mismo Intent: solo cuenta la primera vez.
        if (savedInstanceState == null) radar(intent)
        setContent { val s by graph.settings.flow.collectAsStateWithLifecycle(); NexusTheme(s.calm) { NexusRoot(graph) } }
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { val used = super.dispatchTouchEvent(e)
        if (BuildConfig.DEBUG && e.actionMasked != 2) android.util.Log.i("NEXUS-TEST", "TRAZA toque ${e.actionMasked} en ${e.x.toInt()},${e.y.toInt()} usado $used foco ${hasWindowFocus()} ${lifecycle.currentState}"); return used }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); radar(intent) }

    /** Abre el radar desde un aviso. Solo muestra: cualquier gasto o cambio se confirma en la pantalla. */
    private fun radar(i: Intent) {
        if (i.getBooleanExtra(CODE, false)) { graph.codeGo.value = com.nexus.os.code.CodeGo(com.nexus.os.code.CodeSection.AGENT); i.removeExtra(CODE) }
        if (i.getBooleanExtra(AGENTS, false)) { graph.goTo.value = com.nexus.os.ui.Page.AGENTS; i.removeExtra(AGENTS) }
        if (!i.hasExtra(RADAR)) return
        val id = i.getLongExtra(RADAR, 0)
        graph.radarGo.value = RadarGo(if (id > 0) listOf(id) else emptyList(), i.getBooleanExtra(ANALYZE, false))
        i.removeExtra(RADAR)
    }

    companion object { const val RADAR = "radar"; const val ANALYZE = "analizar"; const val CODE = "codigo"; const val AGENTS = "agentes" }
}
