package com.nexus.os.core

import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.radar.*
import com.nexus.os.core.radar.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.random.Random

/** La salida a internet del radar, con un servidor simulado. */
class RadarGateTest {
    private var clock = 1_800_000_000_000L
    private val saved = mutableMapOf<String, String>()
    private val log = mutableListOf<Pair<Service, Int>>()
    private val asked = mutableListOf<Pair<String, Map<String, String>>>()
    private var answer: (String) -> Reply = { Reply(200, emptyMap(), "[]") }
    private var token: String? = null
    private val memory = object : RadarMemory {
        override suspend fun load(key: String) = saved[key]
        override suspend fun save(key: String, value: String) { saved[key] = value }
        override suspend fun used(service: Service, status: Int, ms: Long) { log += service to status }
    }
    private val gate = Gate({ u, h, _ -> asked += u to h; answer(u) }, memory, { token }) { clock }
    private val sources = Sources(gate, memory) { clock }
    private fun <T> run(f: suspend () -> T): T = kotlinx.coroutines.runBlocking { f() }

    @Test fun soloServidoresConocidos() {
        for (u in listOf("http://api.github.com/x", "https://malo.com/api.github.com", "https://api.github.com.malo.com/x", "https://malo.com?api.github.com/")) assertThrows(u, IllegalArgumentException::class.java) { run { gate.get(Service.GITHUB_CORE, u) } }
        assertTrue(asked.isEmpty())
    }

    @Test fun elTokenSoloVaALaApiDeGithub() {
        token = "github_pat_prueba"
        run { gate.get(Service.GITHUB_CORE, "https://api.github.com/a"); gate.get(Service.GITHUB_FILES, "https://raw.githubusercontent.com/a"); gate.get(Service.HUGGING_FACE, "https://huggingface.co/a"); gate.get(Service.RSS, "https://blog.com/feed") }
        assertEquals(listOf(true, false, false, false), asked.map { "Authorization" in it.second })
    }

    @Test fun sinBuclesTrasUn403o429() {
        answer = { Reply(403, mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "${clock / 1000 + 1800}"), "") }
        val e = assertThrows(RadarWait::class.java) { run { sources.search("ai", "updated") } }
        assertTrue(e.message!!, "30 minutos" in e.message!!)
        repeat(20) { assertThrows(RadarWait::class.java) { run { sources.search("ai", "updated") } } }
        assertEquals("solo una consulta llegó a salir", 1, asked.size)
        clock += 1_801_000; answer = { Reply(200, emptyMap(), """{"total_count":0,"items":[]}""") }
        assertEquals(0, run { sources.search("ai", "updated") }.total)
        answer = { Reply(429, mapOf("Retry-After" to "90"), "") }
        assertEquals(90_000L, assertThrows(RadarWait::class.java) { run { sources.repo("a/b") } }.ms)
        assertTrue("las búsquedas tienen otra cuota", run { sources.runCatching { search("ai", "updated") } }.exceptionOrNull() is RadarWait && asked.size == 4)
    }

    @Test fun reservaParaElUsuario() {
        answer = { Reply(200, mapOf("X-RateLimit-Limit" to "60", "X-RateLimit-Remaining" to "10", "X-RateLimit-Reset" to "${clock / 1000 + 900}"), "[]") }
        run { sources.releases("a/b") }
        assertThrows(RadarWait::class.java) { run { sources.releases("a/b", reserve = 15) } }
        assertNotNull(run { sources.releases("a/b") })
    }

    @Test fun etagSoloTrasGuardar() {
        answer = { Reply(200, mapOf("ETag" to "\"v1\""), "[]") }
        val url = "https://api.github.com/repos/a/b/releases?per_page=10"
        val first = run { sources.releases("a/b", etag = true) }!!
        assertNull("si la app se cierra antes de guardar, se vuelve a pedir", saved["etag:$url"])
        run { first.second() }
        answer = { Reply(304, emptyMap(), "") }
        assertNull(run { sources.releases("a/b", etag = true) }); assertEquals("\"v1\"", asked.last().second["If-None-Match"])
    }

    @Test fun sinConexionYRecuperacion() {
        answer = { throw java.net.UnknownHostException() }
        assertThrows(NoConnection::class.java) { run { sources.repo("a/b") } }
        assertThrows("no insiste", RadarWait::class.java) { run { sources.repo("a/b") } }
        answer = { Reply(200, emptyMap(), """{"id":1,"full_name":"a/b"}""") }
        run { gate.online() }
        assertEquals("a/b", run { sources.repo("a/b") }!!.fullName)
    }

    @Test fun fdroidPorDiferencias() {
        answer = { u -> if (u.endsWith("entry.json")) Reply(200, emptyMap(), """{"timestamp":300,"diffs":{"100":{"name":"/diff/100.json","size":900},"200":{"name":"/diff/200.json","size":90}}}""") else Reply(200, emptyMap(), """{"packages":{"org.a.b":{"metadata":{"name":{"en-US":"Uno"}}}}}""") }
        assertTrue("la primera vez no baja nada", run { sources.fdroid() }.isEmpty()); assertEquals(1, asked.size)
        saved[Sources.FDROID_SEEN] = "200"
        assertEquals("Uno", run { sources.fdroid() }.single().project.name); assertTrue(asked.last().first.endsWith("/diff/200.json")); assertEquals("300", saved[Sources.FDROID_SEEN])
    }

    @Test fun fichaConPocasConsultas() {
        answer = { u -> when {
            "git/trees" in u -> Reply(200, emptyMap(), """{"tree":[${listOf("README.md", "app/build.gradle.kts", "app/src/main/AndroidManifest.xml", "wear/src/main/AndroidManifest.xml", "gradle/libs.versions.toml", "CHANGELOG.md", "node_modules/x/README.md").joinToString(",") { """{"type":"blob","path":"$it"}""" }}]}""")
            "commits/HEAD" in u -> Reply(200, emptyMap(), "a".repeat(40)); "releases" in u -> Reply(200, emptyMap(), "[]")
            u.endsWith("README.md") -> Reply(200, emptyMap(), "# Hola"); u.endsWith("app/src/main/AndroidManifest.xml") -> Reply(200, emptyMap(), "android.permission.CAMERA"); u.endsWith("app/build.gradle.kts") -> Reply(200, emptyMap(), "minSdk = 26")
            else -> Reply(404, emptyMap(), "") } }
        val m = run { Collector(sources).collect(Project(SourceId.GITHUB, "1", "a/b", "a", "b", "", "https://github.com/a/b", license = "MIT"), null) }
        assertEquals(3, log.count { it.first == Service.GITHUB_CORE })
        assertEquals("# Hola", m.readme); assertTrue("CAMERA" in m.manifest!!); assertTrue("26" in m.gradle!!); assertEquals(40, m.commit.length); assertNull(m.changelog)
    }

    @Test fun fuentesRssPropias() {
        assertEquals("https://blog.ana.com/feed.xml", Sources.feedUrl("http://blog.ana.com/feed.xml")); assertEquals("https://ana.com/a.json?x=1", Sources.feedUrl("https://ana.com/a.json?x=1"))
        for (u in listOf("https://192.168.1.1/feed", "https://localhost/feed", "https://router.lan/rss.xml", "file:///etc/passwd", "https://u:p@ana.com/feed", "hola")) assertNull(u, Sources.feedUrl(u))
    }

    @Test fun codificadores() {
        val f = RadarFilter(0, "Mi radar", "star", listOf("a b", "c"), listOf("x"), "Kotlin", setOf(Category.KEYBOARD), 1, 9, 30, "ana", "MIT", true, true, 30, Alert.HIGH)
        assertEquals(f.copy(id = 7), FilterCodec.decode(FilterCodec.encode(f), 7, true, "")); assertNull(FilterCodec.decode("roto", 1, true, ""))
        val p = Project(SourceId.GITHUB, "1", "a/b", "a", "b", "Offline AI keyboard for Android", "https://github.com/a/b", language = "Kotlin"); val m = Material(p, "Hola")
        val s = ReviewCodec.Saved(Facts.of(m, clock), Risk.of(m, false, clock), "r", "c", Brief.of(m, emptyList(), Risk.of(m, false, clock)))
        assertEquals(s, ReviewCodec.decode(ReviewCodec.encode(s)))
        assertEquals(Defaults.interests, InterestCodec.decode(InterestCodec.encode(Defaults.interests)))
        assertEquals("Teclado con IA para Android, funciona sin conexión, con APK, en Kotlin", Blurb.of(p, true))
        val q = Quota(60, null, 5, 9, 2, "x|y"); assertEquals(q, QuotaCodec.decode(QuotaCodec.encode(q)))
    }
}
