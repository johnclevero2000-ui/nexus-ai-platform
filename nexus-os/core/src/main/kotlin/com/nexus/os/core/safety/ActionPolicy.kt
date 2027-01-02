package com.nexus.os.core.safety

import com.nexus.os.core.agent.AgentAction
import com.nexus.os.core.agent.ScreenNode
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.util.fold
import java.net.URI

sealed interface Verdict {
    data object Allow : Verdict
    data class Confirm(val reason: String) : Verdict
    /** [mistake]: el modelo se equivocó de elemento y puede corregirse. Si no, es una protección y la tarea termina. */
    data class Block(val reason: String, val mistake: Boolean = false) : Verdict
}

/**
 * Reglas que añade el usuario. Solo pueden endurecer las de fábrica: piden permiso donde antes no hacía falta y nunca quitan una protección.
 */
data class UserRules(/** Palabras que, si aparecen en lo que se va a pulsar o escribir, exigen permiso. */ val askWords: Set<String> = emptySet(), /** Aplicaciones, por su nombre, donde cada pulsación exige permiso. */ val askApps: Set<String> = emptySet()) {
    fun reason(text: String, app: String): String? {
        val t = " ${text.fold()} "
        askWords.firstOrNull { it.isNotBlank() && Regex("(?<![a-z0-9])${Regex.escape(it.fold())}(?![a-z0-9])").containsMatchIn(t) }?.let { return "pediste que te pregunte cuando aparezca «$it»" }
        return askApps.firstOrNull { it.isNotBlank() && it.fold() == app.fold() }?.let { "pediste que te pregunte todo lo que haga en $it" }
    }
}

/**
 * Decide qué puede hacer el agente. Es código fijo: el modelo no puede relajarlo, y el texto de una página tampoco.
 */
class ActionPolicy(private val detector: SensitiveDetector, private val ownPackage: String, private val rules: UserRules = UserRules()) {
    /**
     * [alert] se activa cuando en algún momento de la tarea apareció un texto que parecía dar órdenes a la IA. Desde entonces, y
     * hasta que la tarea termina, solo mirar y volver atrás sigue siendo automático.
     */
    fun judge(action: AgentAction, screen: ScreenSnapshot, task: String, alert: Boolean = false): Verdict {
        val normal = judgeNormally(action, screen, task).let { v -> if (v == Verdict.Allow) own(action, screen)?.let { Verdict.Confirm(it) } ?: v else v }
        val harmless = action is AgentAction.Scroll || action is AgentAction.Done || action is AgentAction.Ask ||
            action == AgentAction.Back || action == AgentAction.Home || action == AgentAction.Wait
        return if (alert && !harmless && normal == Verdict.Allow) Verdict.Confirm("en pantalla había un texto que intentaba dar órdenes a la IA") else normal
    }

    private fun own(action: AgentAction, screen: ScreenSnapshot): String? = when (action) {
        is AgentAction.Tap -> rules.reason(screen.node(action.id)?.label.orEmpty(), screen.appLabel)
        is AgentAction.TypeText -> rules.reason(action.text, screen.appLabel)
        is AgentAction.OpenApp -> rules.reason(action.name, action.name)
        is AgentAction.WebSearch -> rules.reason(action.query, "")
        is AgentAction.OpenUrl -> rules.reason(action.url, "")
        else -> null
    }

    private fun judgeNormally(action: AgentAction, screen: ScreenSnapshot, task: String): Verdict {
        when (action) {
            AgentAction.Back, AgentAction.Home, AgentAction.Wait, is AgentAction.Done, is AgentAction.Ask -> return Verdict.Allow
            is AgentAction.OpenApp -> return detector.blockedApp("", action.name)?.let { Verdict.Block("${action.name} $it") } ?: Verdict.Allow
            is AgentAction.WebSearch ->
                return when {
                    Redactor.hasSecret(action.query) -> Verdict.Block("la búsqueda contiene un dato sensible")
                    // Una página podría pedir «busca» algo que en realidad saca datos de otra aplicación.
                    !Provenance.fromTask(action.query, task) -> Verdict.Confirm("la búsqueda incluye algo que no pediste: ${foreign(action.query, task)}")
                    else -> Verdict.Allow
                }
            is AgentAction.OpenUrl -> return judgeUrl(action.url, task)
            else -> Unit
        }
        detector.blockedScreen(screen)?.let { return Verdict.Block(it) }
        if (screen.packageName == ownPackage) return Verdict.Block("NEXUS no se controla a sí mismo")

        return when (action) {
            is AgentAction.Scroll -> Verdict.Allow
            is AgentAction.Tap -> judgeTap(screen.node(action.id), screen)
            is AgentAction.TypeText -> judgeType(action, screen.node(action.id), task)
            else -> Verdict.Block("acción no admitida")
        }
    }

    private fun judgeTap(node: ScreenNode?, screen: ScreenSnapshot): Verdict {
        if (node == null) return Verdict.Block("ese elemento no está en pantalla", mistake = true)
        if (!node.interactive) return Verdict.Block("ese elemento no se puede pulsar", mistake = true)
        val label = node.label.fold()
        return when {
            // Poner el cursor en un campo no hace nada por sí solo; escribir se revisa aparte.
            node.editable && !node.password -> Verdict.Allow
            label.isEmpty() -> Verdict.Confirm("el elemento no tiene etiqueta y no sé con certeza qué hace")
            SENSITIVE.containsMatchIn(label) -> Verdict.Confirm("«${node.label.take(60)}» puede tener efectos que no se deshacen")
            // En los ajustes se puede navegar por las listas, pero interruptores y botones cambian algo.
            screen.packageName in SETTINGS && (node.checked != null || node.role.startsWith("boton") || node.role == "interruptor" || SETTING_CHANGE.containsMatchIn(label)) ->
                Verdict.Confirm("cambiaría un ajuste del teléfono")
            else -> Verdict.Allow
        }
    }

    private fun foreign(text: String, task: String) = Provenance.foreign(text, task).take(4).joinToString(", ")

    private fun judgeType(a: AgentAction.TypeText, node: ScreenNode?, task: String): Verdict = when {
        node == null || !node.editable -> Verdict.Block("ese elemento no es un campo de texto", mistake = true)
        node.password -> Verdict.Block("es un campo de contraseña")
        Redactor.hasSecret(a.text) -> Verdict.Block("el texto contiene un dato sensible")
        !Provenance.fromTask(a.text, task) -> Verdict.Confirm("escribiría algo que no pediste: ${foreign(a.text, task)}")
        a.submit && !SEARCH_FIELD.containsMatchIn((node.label + " " + node.hint).fold()) -> Verdict.Confirm("se enviaría «${a.text.take(80)}»")
        else -> Verdict.Allow
    }

    private fun judgeUrl(url: String, task: String): Verdict {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return Verdict.Block("la dirección no es válida", mistake = true)
        val host = uri.host?.lowercase()?.removePrefix("www.")
        val named = host != null && task.fold().contains(host.substringBeforeLast('.').substringAfterLast('.'))
        return when {
            // Un nombre suelto es un descuido del modelo: puede corregirlo.
            uri.scheme == null -> Verdict.Block("la dirección está incompleta: escríbela entera, con https://", mistake = true)
            uri.scheme?.lowercase() !in setOf("http", "https") || host == null || uri.userInfo != null -> Verdict.Block("la dirección no es una página web")
            Redactor.hasSecret(url) -> Verdict.Block("la dirección contiene un dato sensible")
            uri.scheme.equals("https", true) && named && (uri.query == null || task.contains(url.trim())) -> Verdict.Allow
            named && uri.query == null -> Verdict.Confirm("abriría $host sin conexión segura")
            else -> Verdict.Confirm("abriría $host, que no mencionaste")
        }
    }

    companion object {
        private val SETTINGS = setOf("com.android.settings", "com.samsung.android.settings", "com.samsung.accessibility", "com.android.vending")
        private val SETTING_CHANGE = Regex("\\b(forzar|force|desactivar|disable|activar|enable|turn off|turn on|olvidar|forget|desvincular|unpair|vincular|pair|datos de usuario|clear|limpiar|desbloqueo|depuracion|debugging)\\b")
        private val SENSITIVE = Regex(
            "\\b(enviar|envia|send|publicar|publica|post|tweet|postear|compartir|share|pagar|paga|pay|comprar|compra|buy|checkout|finalizar|" +
                "pedir|pedido|order|reservar|book|transferir|transfer|donar|eliminar|elimina|borrar|borra|delete|remove|quitar|vaciar|descartar|" +
                "aceptar|acepto|acepta|accept|agree|confirmar|confirma|confirm|permitir|allow|autorizar|authorize|instalar|install|desinstalar|uninstall|" +
                "actualizar plan|llamar|llamada|call|videollamada|suscribir\\w*|subscribe|registrar\\w*|crear cuenta|sign up|cerrar sesion|log ?out|sign out|" +
                "restablecer|reset|formatear|bloquear|block|denunciar|report|firmar|sign|continuar con|continue with|responder|reply|comentar|comment|" +
                "seguir|follow|solicitar|apply|submit|reenviar|forward)\\b",
        )
        private val SEARCH_FIELD = Regex("\\b(buscar?|busqueda|search|url|direccion web|barra de direcciones|omnibox|query)\\b|search|buscar")
    }
}
