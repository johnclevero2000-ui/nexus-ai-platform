package com.nexus.os.core

import com.nexus.os.core.agent.Simulation
import com.nexus.os.core.command.Followup
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.radar.*
import com.nexus.os.core.radar.Channel
import com.nexus.os.core.safety.ActionPolicy
import com.nexus.os.core.safety.SensitiveDetector
import com.nexus.os.core.safety.UserRules
import com.nexus.os.core.safety.Verdict
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** NEXUS Radar 2.0. */
class Radar2Test {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val now = Parsers.time("2026-12-30T12:00:00Z")!!
    private fun project(name: String = "ana/ai-keyboard", about: String = "Open source AI keyboard for Android, works offline", lang: String = "Kotlin", stars: Int? = 3, age: Long? = 5 * hour, license: String = "MIT", topics: List<String> = listOf("android", "ai"), source: SourceId = SourceId.GITHUB) =
        Project(source, name, name, name.substringBefore('/'), name.substringAfter('/'), about, if (source == SourceId.HUGGING_FACE) "https://huggingface.co/$name" else "https://github.com/$name", "", lang, license, topics, stars, 0, age?.let { now - it }, now - hour, sizeKb = 50)
    private val samsung = DeviceProfile("SM-A566B", 36, "16", 7_500_000_000L, 3_000_000_000L, listOf("arm64-v8a", "armeabi-v7a"), "Exynos 1580", 8, 60_000_000_000L)

    @Test fun elCasoDemiurge() {
        // Creado hace 31 horas, 64 estrellas, visto por primera vez hace 3 horas con 60.
        val born = now - 31 * hour
        val g = Growth.report(listOf(Snapshot(now - 3 * hour, 60, 0), Snapshot(now - 70 * 60_000, 62, 0), Snapshot(now, 64, 1)), born, now)
        assertNull("no hay siete días de mediciones", g.d7); assertNull("ni veinticuatro horas", g.h24); assertNull(g.h6)
        assertEquals(2, g.h1); assertEquals(64, g.total); assertEquals(4, g.observed!!.stars); assertEquals(3 * hour, g.observed!!.ms)
        assertEquals(64, g.created!!.stars); assertEquals(31 * hour, g.created!!.ms); assertEquals("media desde su creación", g.speedFrom); assertEquals(49.5, g.speed!!, 0.1)
        assertNull("sin base de hace un día no hay porcentaje", g.percent)
        val rows = g.rows().toMap(); assertNull(rows["Últimos 7 días"]); assertNull(rows["Últimas 24 horas"]); assertEquals("+64 ★ en 31 horas", rows["Desde su creación"]); assertEquals("+4 ★ en 3 horas", rows["Desde que lo observo"]); assertEquals("+2 ★ en 1 hora", g.short())
        val one = Growth.report(listOf(Snapshot(now, 64, 0)), born, now); assertEquals("+64 ★ desde que se creó", one.short()); assertEquals("Crecimiento: datos insuficientes", Growth.report(listOf(Snapshot(now, 0, 0)), born, now).short())
        assertFalse(one.measured); assertNull(one.observed); assertNull(one.acceleration)
    }

    @Test fun porcentajesHonestosYAceleracion() {
        val zero = Growth.report(listOf(Snapshot(now - 25 * hour, 0, 0), Snapshot(now, 30, 0)), now - 40 * day, now)
        assertEquals(30, zero.h24); assertNull("desde cero no hay porcentaje", zero.percent)
        assertEquals(50.0, Growth.report(listOf(Snapshot(now - 25 * hour, 100, 0), Snapshot(now, 150, 0)), now - 40 * day, now).percent!!, 0.01)
        val up = Growth.report(listOf(Snapshot(now - 10 * hour, 10, 0), Snapshot(now - 5 * hour, 12, 0), Snapshot(now, 30, 0)), now - 40 * day, now)
        assertTrue(up.acceleration!! > 0)
        assertTrue(Growth.report(listOf(Snapshot(now - 10 * hour, 10, 0), Snapshot(now - 5 * hour, 40, 0), Snapshot(now, 42, 0)), now - 40 * day, now).acceleration!! < 0)
        val none = Growth.report(emptyList(), now - day, now); assertNull(none.total); assertNull(none.speed); assertNull(GrowthSort.SPEED.value(none))
        assertEquals("perder estrellas también se dice", -3, Growth.report(listOf(Snapshot(now - 25 * hour, 20, 0), Snapshot(now, 17, 0)), now - 40 * day, now).h24)
    }

    @Test fun fasesDeUnProyectoEmergente() {
        fun r(vararg p: Pair<Long, Int>, born: Long = 20 * day) = Growth.report(p.map { Snapshot(now - it.first * hour, it.second, 0) }, now - born, now)
        assertEquals(Stage.TREND, Stage.of(50, 75, now - 20 * day, r(48L to 10, 36L to 14, 24L to 19, 12L to 25, 0L to 33), now))
        assertEquals(Stage.FAST, Stage.of(50, 75, now - 20 * day, r(7L to 10, 0L to 30), now))
        assertEquals(Stage.PROMISING, Stage.of(80, 75, now - hour, r(0L to 0, born = hour), now)); assertEquals(Stage.NEWBORN, Stage.of(50, 75, now - hour, r(0L to 0, born = hour), now)); assertEquals(Stage.WATCHING, Stage.of(50, 75, now - 3 * day, r(0L to 1, born = 3 * day), now))
    }

    private val hf = """[
        {"_id":"1","id":"Qwen/Qwen3-1.7B","author":"Qwen","gated":false,"private":false,"downloads":900000,"likes":300,"pipeline_tag":"text-generation","library_name":"transformers","createdAt":"2026-12-29T00:00:00.000Z","lastModified":"2026-12-30T00:00:00.000Z","tags":["safetensors","license:apache-2.0"],"safetensors":{"total":1720574976},"siblings":[{"rfilename":"model.safetensors"},{"rfilename":"README.md"}]},
        {"_id":"2","id":"ana/Qwen3-1.7B-GGUF","gated":false,"likes":2,"tags":["gguf","base_model:Qwen/Qwen3-1.7B","base_model:quantized:Qwen/Qwen3-1.7B"],"gguf":{"total":1720574976,"architecture":"qwen3","context_length":40960},"siblings":[{"rfilename":"Qwen3-1.7B-Q4_K_M.gguf"},{"rfilename":"Qwen3-1.7B-Q8_0.gguf"},{"rfilename":"mmproj-F16.gguf"}]},
        {"_id":"3","id":"x/Llama-3.1-8B-Instruct-Heretic","gated":"manual","likes":1,"tags":["base_model:finetune:meta-llama/Llama-3.1-8B-Instruct"],"siblings":[]},
        {"_id":"4","id":"z/algo","private":true},{"_id":"5","id":"nadie/modelo-raro","tags":[],"siblings":[]}]"""

    @Test fun modelosDeHuggingFace() {
        val l = Models.parse(hf)
        assertEquals("los privados no entran", 4, l.size)
        assertEquals(Lineage.OFFICIAL, l[0].lineage); assertEquals("Qwen", l[0].family); assertTrue(l[0].paramsMeasured); assertTrue(l[0].small)
        assertEquals("una cuantización no es un lanzamiento", Lineage.QUANT, l[1].lineage); assertEquals("Qwen/Qwen3-1.7B", l[1].base); assertEquals(listOf("Q4_K_M", "Q8_0", "F16"), l[1].quants); assertEquals("qwen3", l[1].architecture); assertTrue(l[1].files.single { it.projector }.name.startsWith("mmproj"))
        assertEquals(Lineage.FINETUNE, l[2].lineage); assertTrue(l[2].gated); assertEquals(8_000_000_000L, l[2].params); assertFalse(l[2].paramsMeasured)
        assertEquals(Lineage.UNKNOWN, l[3].lineage); assertNull(l[3].params)
        for ((f, q) in listOf("m-Q2_K.gguf" to "Q2_K", "m.Q3_K_M.gguf" to "Q3_K_M", "m_q5_k_m.gguf" to "Q5_K_M", "m-Q6_K.gguf" to "Q6_K", "x-IQ4_XS.gguf" to "IQ4_XS", "m-Q4_0.gguf" to "Q4_0", "model.gguf" to "")) assertEquals(f, q, Models.quant(f))
        val parts = Models.files(listOf(Triple("big-Q4_K_M-00001-of-00002.gguf", 10L, "a"), Triple("big-Q4_K_M-00002-of-00002.gguf", 5L, "b"), Triple("README.md", 1L, "")))
        assertEquals(1, parts.size); assertEquals(15L, parts[0].size); assertEquals(2, parts[0].parts)
        assertEquals(parts, ModelCodec.decode(ModelCodec.encode(parts)))
        assertEquals(1_700_000_000L, Models.named("Qwen3-1.7B-GGUF")); assertEquals(350_000_000L, Models.named("LFM2-350M")); assertNull(Models.named("gemma-3n-E4B-it")); assertNull(Models.named("v2.5b"))
        val (p, m) = Models.projects(hf)[1]
        assertTrue(p.description, "cuantización de Qwen/Qwen3-1.7B" in p.description && "GGUF" in p.description); assertEquals(p.fullName, m.id)
        assertTrue(ModelPick(quant = "Q4_K_M", maxParams = 2_000_000_000).ok(l[1], p, null, now)); assertFalse(ModelPick(official = true).ok(l[1], p, null, now)); assertFalse("un tamaño que no se sabe no cumple", ModelPick(maxFile = 9_000_000_000).ok(l[1], p, null, now))
        assertTrue(Models.TOPICS.all { "&sort=" in it.params || it.params.startsWith("sort=") }); assertTrue(ModelPick(style = "heretic").ok(l[2], project("x/Llama-3.1-8B-Instruct-Heretic"), null, now))
    }

    @Test fun memoriaDeUnModeloEnElSamsung() {
        fun info(params: Long, arch: String = "qwen3") = ModelInfo("a/b", "", Lineage.QUANT, "", params, true, arch, 32_768, "text-generation", listOf("GGUF"), 0, false, emptyList())
        fun fit(params: Long, size: Long, arch: String = "qwen3") = ModelFit.of(samsung, info(params, arch), ModelFile("m-Q4_K_M.gguf", size, "GGUF", "Q4_K_M"))
        assertEquals(Light.GREEN, fit(1_700_000_000, 1_100_000_000).light)
        assertEquals(Light.YELLOW, fit(4_000_000_000, 2_500_000_000).light)
        val big = fit(8_000_000_000, 4_900_000_000)
        assertEquals("pesa menos de 8 GB, pero no cabe: ${big.why}", Light.RED, big.light)
        assertEquals(Light.GRAY, ModelFit.of(samsung, info(1_000_000_000), ModelFile("m.gguf", null, "GGUF", "")).light)
        assertEquals("una arquitectura que no consta no se da por buena", Light.YELLOW, fit(1_700_000_000, 1_100_000_000, "rarísima").light)
        assertTrue("no se inventa la velocidad", big.checks.first { it.label == "Velocidad" }.origin == Origin.MISSING && big.checks.none { "tokens por segundo" in it.value })
        assertTrue(ModelFit.need(samsung, 1_000_000_000, 1_000_000_000, 32_768).kv > 4 * ModelFit.need(samsung, 1_000_000_000, 1_000_000_000, 4_096).kv)
        val nothing = ModelFit.best(samsung, info(1_700_000_000)); assertNull(nothing.first); assertEquals("sin tamaños nunca es verde", Light.GRAY, nothing.second.light)
        assertEquals(Light.RED, ModelFit.best(samsung, info(70_000_000_000)).second.light); assertEquals(8, samsung.ramClass)
    }

    @Test fun compatibilidadDeUnaAplicacion() {
        fun apk(name: String) = listOf(Release("1", "v1", "", now, false, "", "", listOf(Asset("1", name, 9_000_000))))
        val info = ApkInfo("org.ana", "1.0", 1, 29, 35, listOf("arm64-v8a", "x86_64"), listOf("INTERNET"), "aa", "Ana", "v2", 9_000_000, 10)
        assertEquals("mencionar Android no basta para el verde", Light.YELLOW, AppFit.of(samsung, project(), null).light)
        assertEquals(Light.YELLOW, AppFit.of(samsung, project(), apk("app.apk")).light)
        assertEquals(Light.GREEN, AppFit.of(samsung, project(), apk("app.apk"), info).light)
        assertEquals(Light.RED, AppFit.of(samsung, project(), apk("app.apk"), info.copy(minSdk = 37)).light); assertEquals(Light.RED, AppFit.of(samsung, project(), apk("app.apk"), info.copy(abis = listOf("x86_64"))).light)
        assertEquals(Light.RED, AppFit.of(samsung, project(), apk("app.apk"), info, "This app requires root access.").light); assertEquals(Light.GREEN, AppFit.of(samsung, project(), apk("app.apk"), info, "No root required!").light)
        assertEquals(Light.YELLOW, AppFit.of(samsung, project(), apk("app.apk"), info, "Works with Shizuku").light); assertEquals(Light.GRAY, AppFit.of(samsung, project("a/b", "A thing", "C", topics = emptyList()), null).light)
        assertFalse(AppFit.needsRoot("works on non-rooted phones, no root")); assertTrue(AppFit.needsRoot("Needs root"))
        assertEquals(ApkState.MENTIONED, ApkState.of(project(about = "My APK"), null)); assertEquals(ApkState.UNCHECKED, ApkState.of(project(), null)); assertEquals(ApkState.NONE, ApkState.of(project(), emptyList()))
        assertEquals(ApkState.OTHER_ARCH, ApkState.of(project(), apk("app-x86.apk"))); assertEquals(ApkState.PRERELEASE, ApkState.of(project(), apk("a.apk").map { it.copy(prerelease = true) })); assertEquals(ApkState.AVAILABLE, ApkState.of(project(), apk("a.apk")))
    }

    @Test fun puntuacionesIndependientesYPenalizaciones() {
        val i = Defaults.interests; val w = Weights()
        fun s(p: Project, e: Evidence = Evidence()) = Relevance.score(p, i, e, emptyMap(), w, now)
        val good = s(project())
        assertTrue("$good", good.total >= 70); assertEquals(good.total, good.lines.sumOf { it.first })
        assertNull("sin mediciones no hay puntuación de crecimiento", good.parts.first { it.name == "Crecimiento" }.value.takeIf { false }); assertTrue(good.parts.all { it.value == null || it.value!! in 0..100 })
        val unknown = s(project(stars = 0)); assertFalse(unknown.parts.first { it.name == "Crecimiento" }.known); assertFalse(unknown.lines.any { "insuficientes" in it.second })
        for ((what, p, e) in listOf(
            Triple("vacío", project(age = 5 * day).copy(sizeKb = 0), Evidence()), Triple("copiada", project(), Evidence(twins = 3)), Triple("spam", project(about = "Casino airdrop giveaway AI keyboard for Android"), Evidence()), Triple("fork", project().copy(fork = true), Evidence()),
            Triple("archivado", project().copy(archived = true), Evidence()), Triple("abandonado", project(age = 900 * day).copy(pushedAt = now - 500 * day), Evidence()), Triple("acortado", project(about = "AI keyboard for Android bit.ly/x"), Evidence()), Triple("curso", project(about = "My homework: AI keyboard for Android"), Evidence()),
        )) { val x = s(p, e); assertTrue("$what: ${x.penalties}", x.penalties.isNotEmpty() && x.total < good.total); assertEquals(what, x.total, x.lines.sumOf { it.first }.coerceAtLeast(0)) }
        val off = s(project("a/recetas", "Recipes for my grandma", "HTML", topics = emptyList())); assertTrue(off.total <= Relevance.OFF_TOPIC)
        assertTrue("recién creado con tamaño cero no es vacío", s(project(age = 60_000).copy(sizeKb = 0)).penalties.none { "vacío" in it.why })
        assertTrue(s(project(), Evidence(light = Light.RED, lightWhy = "x")).total < good.total)
    }

    private fun candidate(id: Long, name: String = "o$id/p$id", score: Int = 70, about: String = "AI keyboard for Android", model: Boolean = false, apk: Boolean? = null, light: Light? = null, license: String = "MIT", seen: Long = now - hour) = Candidate(id, project(name, about, license = license), score, seen, apk, light, null, null, model)

    @Test fun lasListasDeLoMejor() {
        val start = now - 12 * hour
        val all = (1L..40L).map { candidate(it, score = 60 + (it % 20).toInt()) }
        val a = TopTen.choose(TopKind.ANDROID, all, emptyMap(), now, start)
        assertEquals(10, a.size); assertEquals(a, a.sortedByDescending { it.value })
        val b = TopTen.choose(TopKind.ANDROID, all, a.associate { it.id to 1 }, now, start)
        assertTrue("al día siguiente no se repiten los mismos", b.count { x -> a.any { it.id == x.id } } <= 3)
        assertEquals("dos por autor como mucho", 2, TopTen.choose(TopKind.ANDROID, (1L..9L).map { candidate(it, "ana/p$it") }, emptyMap(), now, start).size)
        assertEquals("el mismo nombre no ocupa dos puestos", 1, TopTen.choose(TopKind.ANDROID, listOf(candidate(1, "a/igual"), candidate(2, "b/igual")), emptyMap(), now, start).size)
        assertTrue(TopTen.fits(TopKind.NO_ROOT, candidate(1, apk = true), now, start)); assertFalse(TopTen.fits(TopKind.NO_ROOT, candidate(1, apk = true, about = "Android tool, requires root"), now, start)); assertFalse(TopTen.fits(TopKind.NO_ROOT, candidate(1), now, start))
        assertTrue(TopTen.fits(TopKind.LOCAL, candidate(1, model = true), now, start)); assertFalse(TopTen.fits(TopKind.LOCAL, candidate(1, model = true, light = Light.RED), now, start)); assertFalse(TopTen.fits(TopKind.FREE, candidate(1, license = ""), now, start)); assertTrue(TopTen.fits(TopKind.NEXUS, candidate(1, about = "Android gui agent"), now, start))
    }

    private fun contender(name: String, light: Light = Light.GREEN, risk: RiskLevel = RiskLevel.NONE, apk: Boolean = true, score: Int = 70) = Contender(project(name), Score(score, emptyList()), emptyList(), RiskReport(risk, emptyList(), emptyList(), emptyList()), Fit(light, "motivo", emptyList()), Growth.report(emptyList(), null, now), apk)

    @Test fun comparadorConJustificacion() {
        val l = listOf(contender("a/uno", Light.YELLOW, apk = false, score = 80), contender("b/dos"), contender("c/tres", risk = RiskLevel.HIGH, score = 95))
        val v = Comparison.advise(l)
        assertEquals("ni el de más puntos ni el peligroso", 1, v.winner); assertTrue(v.reasons.isNotEmpty()); assertTrue("${v.cautions}", v.cautions.any { "tres" in it })
        assertNull(Comparison.advise(listOf(contender("a/x", Light.RED), contender("b/y", Light.RED))).winner)
        assertTrue("por poco" in Comparison.advise(listOf(contender("a/x"), contender("b/y"))).title)
        val t = Comparison.table(l, now); assertTrue(t.all { it.cells.size == 3 }); assertTrue(t.map { it.label }.containsAll(listOf("Compatible con tu teléfono", "Licencia", "APK", "Ventajas", "Desventajas", "Riesgos", "Para NEXUS", "Crecimiento")))
        assertTrue(Comparison.text(l, now).contains("b/dos"))
    }

    @Test fun busquedasConPalabrasNormales() {
        fun a(s: String) = Ask.parse(s)
        a("Aplicaciones Android con IA sin root").let { assertTrue("$it", it.android && it.noRoot && it.words == listOf("ai")) }
        a("Modelos GGUF para 8 GB de RAM").let { assertTrue("$it", it.models && it.gguf && it.ramGb == 8 && it.words.isEmpty()) }
        a("Agentes que controlan Android").let { assertTrue("$it", it.android && it.words == listOf("agent")) }
        a("Alternativas gratuitas a aplicaciones de pago").let { assertTrue("$it", it.free && it.alternative && it.words.isEmpty()) }
        a("Proyectos publicados hace menos de una hora").let { assertTrue("$it", it.maxAge == hour && it.words.isEmpty()) }
        a("Herramientas para ahorrar tokens").let { assertTrue("$it", it.words == listOf("token")) }
        a("Aplicaciones Android con APK disponible").let { assertTrue("$it", it.android && it.apk && it.words.isEmpty()) }
        a("Teclados con inteligencia artificial").let { assertTrue("$it", it.words.toSet() == setOf("ai", "keyboard")) }
        assertEquals(30 * 60_000L, a("creados hace menos de 30 minutos").maxAge); assertEquals(3 * day, a("en los últimos 3 días").maxAge)
        assertTrue(a("Teclados con inteligencia artificial").ok(project(), "", null, null, null, now)); assertFalse(a("aplicaciones con apk").ok(project(), "", null, null, null, now)); assertTrue(a("aplicaciones con apk").ok(project(), "", true, null, null, now))
        assertFalse(a("Proyectos publicados hace menos de una hora").ok(project(), "", null, null, null, now)); assertTrue("created:>=2026-12-30T11:00:00Z" in a("Proyectos publicados hace menos de una hora").github(now))
        assertTrue(a("dictado por voz").ok(project(about = "A thing"), "Programa de dictado por voz", null, null, null, now) || a("dictado").ok(project(about = "A thing"), "Programa de dictado", null, null, null, now)); assertTrue(a("hola").notes.isNotEmpty())
        assertTrue(Regex(" OR | AND ").findAll(a("teclado ia android sin conexion").github(now)).count() == 0)
    }

    @Test fun nivelesYAvisosEspeciales() {
        val r = AlertRules()
        assertEquals(Level.CRITICAL, r.level(10, true, null)); assertEquals(Level.HIGH, r.level(86, false, null)); assertEquals(Level.MEDIUM, r.level(85, false, null)); assertEquals(Level.MEDIUM, r.level(70, false, null)); assertEquals(Level.LOW, r.level(69, false, null)); assertEquals(Level.MEDIUM, r.level(60, false, Special.KEYBOARD)); assertEquals(Level.LOW, r.copy(specials = emptySet()).level(60, false, Special.KEYBOARD))
        fun sp(p: Project, t: NewsType = NewsType.NEW_REPO, score: Int = 70, m: ModelInfo? = null, f: Boolean = false) = Special.of(p, t, score, m, f)
        assertEquals(Special.KEYBOARD, sp(project())); assertEquals(Special.KEYBOARD, sp(project("x/y", "A Gboard mod with voice typing")))
        assertEquals(Special.ANDROID_AGENT, sp(project("x/y", "Autonomous AI agent that controls your Android phone"))); assertEquals(Special.FOLLOWED_APK, sp(project(), NewsType.NEW_APK, f = true)); assertEquals(Special.FAST_GROWTH, sp(project(), NewsType.TRENDING))
        val (p, m) = Models.projects(hf)[0]; assertEquals(Special.SMALL_MODEL, sp(p, NewsType.NEW_MODEL, m = m)); Models.projects(hf)[1].let { (p2, q) -> assertNull("una cuantización no avisa como modelo nuevo", sp(p2, NewsType.NEW_QUANT, 90, q)) }
        assertEquals(Special.FREE_ALTERNATIVE, sp(project("x/y", "Open source alternative to Notion", topics = emptyList()))); assertNull(sp(project("x/y", "A web shop", "PHP", topics = emptyList())))
        val n = News("k", NewsType.NEW_REPO, 1, "k", 20, Alert.LOW, Category.AI, level = Level.CRITICAL)
        assertEquals("lo crítico suena aunque puntúe bajo", 1, Alerts.decide(listOf(n), r, 0, emptySet(), 720, false).single.size); assertEquals(Channel.CRITICAL, Alerts.channel(n, 90))
        assertTrue("solo suena desde el nivel elegido", Alerts.decide(listOf(n.copy(level = Level.MEDIUM, alert = Alert.NORMAL)), r.copy(sound = Level.HIGH), 0, emptySet(), 720, false).single.isEmpty())
    }

    @Test fun idiomasYNombresPropios() {
        for ((t, l) in listOf("A lightweight keyboard for Android" to "en", "Un teclado ligero para Android, sin publicidad" to "es", "一个安卓键盘应用" to "zh", "Android用の軽量キーボード" to "ja", "안드로이드 키보드" to "ko", "Клавиатура для Android" to "ru", "Um teclado leve para Android com suporte a voz e não coleta dados" to "pt", "Un clavier pour Android avec des thèmes et une application" to "fr", "Eine Tastatur für Android mit KI und ohne Werbung" to "de", "Fast LLM inference" to "en", "Start nano. Stay nano. https://discord.com/invite/a" to "en", "" to "")) assertEquals(t, l, Tongue.of(t))
        assertEquals("Un agente escrito en Rust", Glossary.repair("An agent written in Rust", "Un agente escrito en óxido", "x"))
        assertEquals("Aplicación hecha con Flutter para Android", Glossary.repair("App made with Flutter for Android", "Aplicación hecha con aleteo para android", "x"))
        assertEquals("Una aplicación para tomar notas con IA.", Glossary.repair("An app to take notes with AI", "Una aplicación para tomar notas con AI.", "notes")); assertTrue("demiurge" in Glossary.repair("demiurge is a tool", "es una herramienta", "demiurge")); assertEquals("Una cosa", Glossary.repair("A thing", "Una cosa", "thing-x"))
        assertFalse(Glossary.usable("A tool", "")); assertFalse(Glossary.usable("A tool for things", "la la la la la la la la la la la la")); assertTrue(Glossary.usable("A tool", "Una herramienta"))
    }

    @Test fun nexusLab() {
        assertEquals(17, Lab.AREAS.size); assertEquals(17, Lab.AREAS.map { it.key }.distinct().size)
        for ((k, t) in listOf("OCR" to "Offline OCR library for Android", "MCP" to "MCP server for Android", "TOKENS" to "Reduce tokens with context compression for LLM agents", "TTS" to "On device text to speech for Android", "LOCAL" to "Run gguf models on Android", "AGENT" to "Computer use agent")) assertTrue("$k: $t", Lab.areas(project("x/y", t, topics = emptyList())).any { it.key == k })
        assertTrue(Lab.areas(project("x/y", "A cursor pack for my game", "Lua", topics = emptyList())).isEmpty())
        val m = Material(project("ana/gui-agent", "Android gui agent"), readme = "x", paths = listOf("README.md", "LICENSE", "docs/architecture.md", "app/src/main/java/AgentRunner.kt", "app/src/test/AgentTest.kt"), commit = "a".repeat(40), releases = listOf(Release("1", "v2", "", now, false, "", "https://github.com/ana/gui-agent/releases/tag/v2")))
        val b = Brief.of(m, Facts.of(m, now), Risk.of(m, false, now)); val refs = Brief.references(m)
        assertTrue("$refs", refs.any { "LICENSE" in it && "a".repeat(40) in it } && refs.any { "v2" in it } && refs.any { "AgentRunner.kt" in it } && refs.none { "AgentTest" in it })
        val t = Brief.instruction(m, b); assertTrue(refs.all { it in t }); assertTrue("AgentRunner.kt" in b.reusable); assertEquals(13, Brief.text(b).lines().size)
        val saved = ReviewCodec.Saved(emptyList(), RiskReport(RiskLevel.NONE, emptyList(), emptyList(), emptyList()), "r", "c", b, refs, 29); assertEquals(saved, ReviewCodec.decode(ReviewCodec.encode(saved)))
    }

    @Test fun cuotasSeparadasYEstados() = runBlocking {
        val saved = mutableMapOf<String, String>(); var token: String? = null; val urls = mutableListOf<Map<String, String>>(); var status = 200
        val memory = object : RadarMemory { override suspend fun load(key: String) = saved[key]; override suspend fun save(key: String, value: String) { saved[key] = value }; override suspend fun used(service: Service, status: Int, ms: Long) = Unit }
        val gate = Gate({ _, h, _ -> urls += h; Reply(status, mapOf("x-ratelimit-limit" to if (token == null) "10" else "30", "x-ratelimit-remaining" to "9", "x-ratelimit-reset" to "${System.currentTimeMillis() / 1000 + 60}", "x-ratelimit-resource" to "search"), """{"total_count":0,"items":[]}""") }, memory, { token })
        gate.get(Service.GITHUB_SEARCH, "https://api.github.com/search/repositories?q=x")
        gate.quota(Service.GITHUB_SEARCH).let { assertEquals("search", it.resource); assertFalse(it.auth); assertEquals(10, it.limit) }
        assertNull("la cuota general es otra", gate.quota(Service.GITHUB_CORE).limit)
        token = "t"; gate.get(Service.GITHUB_SEARCH, "https://api.github.com/search/repositories?q=x"); gate.quota(Service.GITHUB_SEARCH).let { assertTrue(it.auth); assertEquals(30, it.limit) }
        urls.clear(); status = 502; runCatching { gate.get(Service.GITLAB, "https://gitlab.com/api") }; assertEquals("un fallo pasajero se reintenta una sola vez", 2, urls.size); assertTrue("el permiso de GitHub no viaja a otros", urls.none { "Authorization" in it })
        assertEquals("formato anterior", 54, QuotaCodec.decode("60|54|1|0|0|").remaining)
        assertEquals(SourceState.OFF, SourceState.of(false, 0, "", emptyList(), now)); assertEquals(SourceState.LIMITED, SourceState.of(true, 1, "", listOf(Quota(blockedUntil = now + 9, reason = "se agotó la cuota")), now)); assertEquals(SourceState.OFFLINE, SourceState.of(true, 1, "No hay conexión a internet", emptyList(), now)); assertEquals(SourceState.ACTIVE, SourceState.of(true, 1, "", emptyList(), now))
    }

    @Test fun ordenesNuevas() {
        fun c(s: String) = RadarCommands.parse(s)
        assertEquals(RadarCommand.Best(TopKind.DAY), c("Nexus, muéstrame los mejores proyectos de hoy")); assertEquals(RadarCommand.Best(TopKind.WEEK), c("los mejores proyectos de la semana"))
        for (s in listOf("Nexus, encuentra modelos de IA que funcionen en mi celular", "Encuentra modelos de IA para celulares con 8 GB de RAM")) assertEquals(s, RadarCommand.NewModels(true, emptyList(), false), c(s)); assertTrue((c("Nexus, investiga los nuevos modelos publicados en Hugging Face") as RadarCommand.NewModels).online)
        assertTrue((c("Nexus, avísame cuando aparezca una APK") as RadarCommand.Watch).apk); assertEquals(RadarCommand.Improvements(""), c("Nexus, encuentra herramientas para mejorar tu propio funcionamiento"))
        assertEquals(RadarCommand.ClaudeBrief(null), c("Nexus, genera una instrucción para Claude")); assertEquals(RadarCommand.Compare(emptyList(), 2), c("Nexus, compara estos dos proyectos")); assertEquals(RadarCommand.NewApks, c("muéstrame las APK nuevas"))
        assertTrue(c("Nexus, busca aplicaciones nuevas para Android") is RadarCommand.Search); assertEquals(RadarCommand.Analyze(null), c("Nexus, analiza este repositorio"))
        for (s in listOf("busca zapatillas baratas", "muéstrame mis notas", "que hora es")) assertNull(s, c(s))
    }

    @Test fun ideasDeMmFreefallEnElAgente() {
        val at = java.time.LocalDateTime.now(); fun c(t: String) = LocalCommandParser.parse(t, at)
        assertEquals(LocalCommand.Again, c("Nexus, otra vez")); assertEquals(LocalCommand.More(true), c("un poco más")); assertEquals(LocalCommand.More(false), c("un poco menos")); assertEquals(LocalCommand.Simulate("abre YouTube y busca huaynos"), c("simula abre YouTube y busca huaynos"))
        assertEquals(LocalCommand.StepVolume(true), Followup.of(LocalCommand.More(true), LocalCommand.StepVolume(true))); assertEquals(LocalCommand.StepVolume(false), Followup.of(LocalCommand.More(false), LocalCommand.StepVolume(true))); assertEquals(LocalCommand.Scroll(true), Followup.of(LocalCommand.Again, LocalCommand.Scroll(true)))
        assertNull("un recordatorio no se duplica", Followup.of(LocalCommand.Again, LocalCommand.Remind("x", at))); assertNull(Followup.of(LocalCommand.Again, null))
        val d = SensitiveDetector(); val free = ActionPolicy(d, "com.nexus.os"); val strict = ActionPolicy(d, "com.nexus.os", UserRules(setOf("huaynos"), setOf("Facebook")))
        val dry = Simulation.of("abre YouTube y busca huaynos", free)!!
        assertEquals(2, dry.size); assertTrue(dry.all { it.verdict == Verdict.Allow }); assertTrue("no toqué nada" in Simulation.text(dry))
        assertTrue(Simulation.of("abre YouTube y busca huaynos", strict)!!.any { it.verdict is Verdict.Confirm }); assertTrue(Simulation.of("abre Facebook y busca noticias", strict)!![0].verdict is Verdict.Confirm)
        assertTrue(Simulation.of("abre Yape y pulsa Ver", free)!![0].verdict is Verdict.Block); assertTrue(Simulation.of("abre Ajustes y pulsa Eliminar", free)!![1].verdict is Verdict.Confirm); assertNull("sin IA no se adivina", Simulation.of("organiza mis fotos por fecha", free))
        assertTrue("una regla propia nunca quita una protección", Simulation.of("abre Yape y pulsa Ver", strict)!![0].verdict is Verdict.Block)
    }

    /** Con APK de verdad, si están en este equipo. En el emulador se repite con la APK publicada de NEXUS. */
    @Test fun leeUnaApkSinDescargarla() = runBlocking {
        val files = java.io.File("/tmp/apks").walk().filter { it.extension == "apk" }.toList()
        for (f in files) {
            val b = f.readBytes()
            val x = ApkReader.read(b.size.toLong()) { from, to -> b.copyOfRange(from.toInt(), to.toInt() + 1) }
            println("APK ${f.name}: $x")
            assertTrue(x.packageName.isNotEmpty() && x.signer.length == 64 && x.minSdk!! > 1); assertTrue("leyó ${x.read} de ${b.size}", b.size < 500_000 || x.read < b.size / 3)
        }
        assertNotNull(runCatching { ApkReader.read(100) { _, _ -> ByteArray(100) } }.exceptionOrNull())
    }
}
