package com.nexus.os.core

import com.nexus.os.core.code.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Construir por partes: el plan, los permisos y el servidor propio. */
class BlueprintTest {
    private val answer = """Claro:
```json
{"resumen":"Un bot que avisa si va a llover","preguntas":["¿En qué ciudad?"],"partes":[
 {"titulo":"Comando /lluvia","hace":"Dice si va a llover hoy","prueba":"/lluvia Ilo responde sí o no","internet":[{"sitio":"https://api.open-meteo.com/v1","para":"pronóstico","precio":"gratis"},{"sitio":"192.168.1.1"},{"sitio":"localhost"}],"claves":[{"nombre":"mapa-clave","para":"mapas.com","precio":"de pago"},{"nombre":"TELEGRAM_TOKEN"}]},
 {"titulo":"Aviso diario","hace":"Avisa a las 7","internet":["api.open-meteo.com"]}, {"nada":1}],"no":["Llamar por teléfono: se envía un audio"]}
```"""

    @Test fun leeElPlanYLimpiaLosPermisos() {
        val b = Blueprints.read(answer, Blueprint("avísame si llueve")); assertEquals(listOf("Comando /lluvia", "Aviso diario"), b.parts.map { it.title }); assertEquals(listOf(1, 2), b.parts.map { it.id }); val p = b.parts[0]
        assertEquals("ni la red de casa ni direcciones raras", listOf("api.open-meteo.com"), p.hosts.map { it.name }); assertEquals("las claves del bot no se prestan", listOf("MAPA_CLAVE"), p.keys.map { it.name }); assertEquals("de pago", p.keys[0].price); assertEquals(1, b.limits.size)
        assertTrue("nada se aprueba solo", b.hosts.isEmpty() && b.keys.isEmpty()); assertEquals(2, b.missing(p).size); val ok = b.copy(hosts = setOf("api.open-meteo.com"), refused = setOf("MAPA_CLAVE")); assertTrue(ok.missing(p).isEmpty())
        val g = Blueprints.goal(ok, p, Building.BOT); assertTrue(g, "Internet permitido: api.open-meteo.com" in g && "no quiso permitir: MAPA_CLAVE" in g && "Se hará después: Aviso diario" in g); assertEquals(ok, Blueprints.decode(Blueprints.encode(ok)))
        for (bad in listOf("no sé", "{}", "{\"partes\":[]}")) assertThrows(bad, CodeException::class.java) { Blueprints.read(bad, Blueprint()) }; assertNull(Blueprints.decode("x"))
    }

    @Test fun rehacerElPlanConservaLoHecho() {
        val one = Blueprints.read(answer, Blueprint("x")); val done = one.set(one.parts[0].copy(status = PartStatus.DONE)); val two = Blueprints.read(answer, done); assertEquals(3, two.parts.size); assertEquals(PartStatus.DONE, two.parts[0].status); assertEquals(3, two.parts.map { it.id }.toSet().size); assertEquals(two.parts[1], two.next)
        val more = two.add(" /chiste ", "Cuenta un chiste"); assertEquals("/chiste", more.parts.last().title); assertEquals(more.parts.size, more.parts.map { it.id }.toSet().size)
    }

    @Test fun losPermisosSoloLosDaLaPersona() {
        for (x in listOf("api.ejemplo.com", "HTTPS://API.Ejemplo.com/v1?x=1", "cdn.jsdelivr.net", "xn--caf-dma.com")) assertTrue(x, Permits.host(x) != null); for (x in listOf("localhost", "127.0.0.1", "10.0.0.2", "router.local", "proyecto.nexus.invalid", "a b.com", "com", "", "*.com", "metadata.google.internal", "host:8080", "https://u@h.com")) assertNull(x, Permits.host(x))
        assertEquals("CLIMA_CLAVE", Permits.key("clima clave")); for (x in listOf("WHATSAPP_TOKEN", "IA_CLAVE", "PATH", "x", "1A", "LD_PRELOAD")) assertNull(x, Permits.key(x))
        val pol = ToolPolicy(CodeMode.AGENT, ToolPolicy.DEFAULT + (ToolKind.WRITE to Permission.AUTO)); for (t in listOf(Tool.create_file, Tool.propose_patch, Tool.delete_file)) assertTrue("$t", pol.decide(Call(t, mapOf("path" to "permisos.json"), emptyMap(), emptyList()), false) is Verdict.Deny)
        assertTrue(pol.decide(Call(Tool.rename_file, mapOf("path" to "a.json", "to" to "permisos.json"), emptyMap(), emptyList()), false) is Verdict.Deny)
        val (h, k) = Blueprints.asks(listOf("Necesita internet: api.ejemplo.com.", "Falta algo", "Necesita clave: `mapa_clave`", "Necesita internet: localhost")); assertEquals(listOf("api.ejemplo.com"), h.map { it.name }); assertEquals(listOf("MAPA_CLAVE"), k.map { it.name })
    }

    @Test fun servidorPropioSinPisarNada() {
        val mine = mapOf("package.json" to "{}", ".gitignore" to "*.db\n"); val f = WebStudio.server("Mi Web", listOf("api.ejemplo.com"), listOf("MAPA_CLAVE")) { mine[it] }; assertFalse("lo que ya tenías se queda", "package.json" in f); assertTrue("servidor/rutas.js" in f && "MAPA_CLAVE=" in f.getValue(".env.example") && "api.ejemplo.com" in f.getValue("permisos.json")); assertEquals("*.db\n.env\nmemoria/\nnode_modules/\n", f.getValue(".gitignore"))
        f.forEach { (p, t) -> assertTrue(p, Paths.ok(p)); assertNull("$p ${Checker.check(p, t)}", Checker.check(p, t).firstOrNull { it.error }); assertEquals(p, t, CodeRedactor.redact(t)) }; val all = mine + f; assertTrue(WebStudio.hasServer(all.keys)); assertTrue(WebStudio.server("x", emptyList(), emptyList()) { all[it] }.isEmpty())
        System.getenv("NEXUS_ESTUDIO")?.let { d -> val page = Templates.files(ProjectKind.IDEA, "Mi Web"); (page + WebStudio.server("Mi Web", listOf("api.ejemplo.com"), listOf("MAPA_CLAVE")) { page[it] }).forEach { (p, t) -> java.io.File("$d/servidor-web/$p").apply { parentFile!!.mkdirs(); writeText(t) } } }
        val g = WebBrief.guide("S/", true); assertTrue("servidor/rutas.js" in g && "Una clave nunca va en el HTML" in g); assertFalse("rutas.js" in WebBrief.guide("S/"))
    }
}
