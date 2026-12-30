package com.nexus.os.core.radar

import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold

enum class Origin(val label: String, val mark: String) {
    CONFIRMED("Confirmado", "✓"), DECLARED("Lo dice el desarrollador", "💬"), ESTIMATED("Estimación", "≈"), MISSING("No disponible", "–"),
}

data class Fact(val label: String, val value: String, val origin: Origin, val source: String = "")

/** Lo que se pudo consultar de un proyecto. Null = no se encontró o no se pidió. */
data class Material(
    val project: Project,
    val readme: String? = null,
    val licenseText: String? = null,
    val manifest: String? = null,
    val gradle: String? = null,
    val changelog: String? = null,
    val releases: List<Release>? = null,
    val paths: List<String>? = null,
    val commit: String = "",
)

/** Recorta un README a lo que ayuda a entender el proyecto. Quita insignias, imágenes, HTML, tablas de contenido, agradecimientos y código largo. */
object Readme {
    private val SKIP = Regex("(?i)^#{1,6}\\s*(?:[^\\p{L}]*)\\s*(?:table of contents|contents|contributors?|contributing|sponsors?|backers|star history|stargazers|acknowledg\\w*|credits|thanks|support(?: me| us)?|donate|donations?|translations?|community|changelog|code of conduct|citation|security policy|índice|colaborador\\w*|agradecimientos|créditos)\\b.*$")
    private val USEFUL = Regex("(?i)feature|característic|about|overview|what|why|require|requisit|install|instal|usage|uso|compatib|support|permission|permiso|privacy|privacidad|limitation|limitac|model|how it works|cómo funciona|quick ?start|download|descarg|roadmap|license|licencia")

    data class Trimmed(val text: String, val suspicious: Boolean, val originalChars: Int)

    fun trim(raw: String, max: Int): Trimmed {
        val guarded = InjectionGuard.clean(raw.take(200_000))
        val plain = guarded.text
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), " ").replace(Regex("(?is)<(?:script|style|svg|picture|details)[^>]*>.*?</(?:script|style|svg|picture)>"), " ")
            .replace(Regex("(?s)```.*?```")) { m -> m.value.lines().let { l -> if (l.size <= 6) m.value else "" } }
            .replace(Regex("\\[!\\[[^\\]]*]\\([^)]*\\)]\\([^)]*\\)"), "").replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "").replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\[([^\\]]+)]\\((?:[^)]*)\\)"), "$1").replace(Regex("^\\[[^\\]]+]:.*$", RegexOption.MULTILINE), "")
        // Por secciones: fuera las que no describen el proyecto; primero las que sí.
        val sections = mutableListOf<Pair<String, StringBuilder>>("" to StringBuilder())
        for (line in plain.lines()) if (line.trimStart().startsWith("#")) sections += line.trim() to StringBuilder() else sections.last().second.append(line.trim()).append('\n')
        val kept = sections.filterNot { SKIP.matches(it.first) }.map { (h, b) -> h to b.toString().replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{2,}"), "\n").trim() }.filter { it.second.length > 15 || it.first.isEmpty() && it.second.isNotEmpty() }
        val head = kept.take(2)
        val ranked = head + kept.drop(2).sortedByDescending { if (USEFUL.containsMatchIn(it.first)) 1 else 0 }
        val out = StringBuilder()
        for ((h, b) in ranked) {
            val room = max - out.length
            if (room < 120) break
            val piece = (if (h.isEmpty()) "" else "$h\n") + b.clip(minOf(room, max / 3))
            out.append(piece.clip(room)).append('\n')
        }
        return Trimmed(out.toString().trim(), guarded.suspicious, raw.length)
    }
}

enum class RiskLevel(val label: String) {
    NONE("Sin alertas detectadas en la revisión realizada"), REVIEW("Requiere revisión"), HIGH("Riesgo elevado"), INSUFFICIENT("Información insuficiente"),
}

data class RiskReport(val level: RiskLevel, val signals: List<String>, val reviewed: List<String>, val pending: List<String>) {
    val note get() = "Es una revisión informativa y parcial. No demuestra que la aplicación sea segura."
}

/** Señales de riesgo a la vista. Va aparte de la relevancia: un proyecto popular puede ser peligroso y uno desconocido, no. */
object Risk {
    private val DANGEROUS = mapOf(
        "READ_SMS" to "leer tus SMS", "RECEIVE_SMS" to "recibir tus SMS", "SEND_SMS" to "enviar SMS", "READ_CONTACTS" to "leer tus contactos", "READ_CALL_LOG" to "leer tus llamadas", "CALL_PHONE" to "llamar por teléfono",
        "RECORD_AUDIO" to "usar el micrófono", "CAMERA" to "usar la cámara", "ACCESS_FINE_LOCATION" to "saber tu ubicación exacta", "ACCESS_BACKGROUND_LOCATION" to "saber tu ubicación en segundo plano",
        "MANAGE_EXTERNAL_STORAGE" to "acceder a todos tus archivos", "REQUEST_INSTALL_PACKAGES" to "instalar aplicaciones", "SYSTEM_ALERT_WINDOW" to "mostrarse sobre otras aplicaciones", "BIND_ACCESSIBILITY_SERVICE" to "leer y controlar la pantalla (accesibilidad)",
        "BIND_DEVICE_ADMIN" to "administrar el dispositivo", "BIND_NOTIFICATION_LISTENER_SERVICE" to "leer tus notificaciones", "QUERY_ALL_PACKAGES" to "ver todas tus aplicaciones", "PACKAGE_USAGE_STATS" to "ver qué aplicaciones usas", "BIND_VPN_SERVICE" to "crear una VPN", "BIND_INPUT_METHOD" to "ver todo lo que escribes (es un teclado)",
    )
    private val CRITICAL = setOf("READ_SMS", "RECEIVE_SMS", "SEND_SMS", "REQUEST_INSTALL_PACKAGES", "BIND_DEVICE_ADMIN", "BIND_ACCESSIBILITY_SERVICE")
    private val SHADY = Regex("(?<![a-z0-9])(?:mod apk|modded|cracked?|premium unlocked|keygen|bypass (?:license|payment|subscription)|free premium|hack tool|stealer|token grabber|rat|fud|crypter|spyware|follower bot|account generator)(?![a-z0-9])")

    fun permissions(manifest: String): List<String> = Regex("android\\.permission\\.([A-Z_]+)").findAll(manifest).map { it.groupValues[1] }.distinct().toList()

    fun of(m: Material, suspiciousText: Boolean, now: Long): RiskReport {
        val p = m.project
        val signals = mutableListOf<Pair<Int, String>>()
        val reviewed = mutableListOf("Datos públicos del proyecto")
        val pending = mutableListOf<String>()
        fun checked(what: String, ok: Boolean) { if (ok) reviewed += what else pending += what }
        checked("README", m.readme != null); checked("Licencia", p.license.isNotEmpty() || m.licenseText != null); checked("Permisos (AndroidManifest.xml)", m.manifest != null); checked("Publicaciones y archivos", m.releases != null); checked("Dependencias (Gradle)", m.gradle != null)
        pending += "Código fuente completo"
        if (m.releases?.any { it.apks.isNotEmpty() } == true) pending += "Contenido de la APK"

        if (suspiciousText) signals += 2 to "Su documentación contiene un texto que intenta dar órdenes a una IA. Se retiró"
        if (SHADY.containsMatchIn(p.text) || SHADY.containsMatchIn(m.readme.orEmpty().take(6_000).fold())) signals += 3 to "Se describe con términos propios de programas piratas o maliciosos"
        if (p.archived) signals += 1 to "El desarrollador lo archivó: ya no se mantiene"
        if (p.license.isEmpty() && m.licenseText == null && p.source != SourceId.HACKER_NEWS && p.source != SourceId.RSS) signals += 1 to "No declara licencia: en principio no tienes permiso para reutilizarlo"
        if (p.pushedAt != null && now - p.pushedAt > 365 * RadarFilter.DAY) signals += 1 to "Lleva más de un año sin cambios"
        val apks = m.releases.orEmpty().flatMap { it.apks }
        if (apks.isNotEmpty() && apks.none { it.digest.isNotEmpty() }) signals += 1 to "Sus APK no publican una huella (hash) para comprobar que no se alteraron"
        if (apks.isNotEmpty() && m.paths != null && m.paths.none { it.endsWith("AndroidManifest.xml") || it.endsWith("build.gradle") || it.endsWith("build.gradle.kts") || it.endsWith("pubspec.yaml") || it.endsWith("package.json") || it.endsWith(".csproj") }) signals += 3 to "Ofrece una APK, pero en el repositorio no está el código con el que se hizo"
        if (m.paths != null && m.paths.any { it.endsWith(".apk") || it.endsWith(".exe") || it.endsWith(".dll") }) signals += 2 to "Guarda programas ya compilados entre el código"
        m.manifest?.let { x ->
            val asked = permissions(x).filter { it in DANGEROUS }
            if (asked.isNotEmpty()) signals += (if (asked.any { it in CRITICAL }) 2 else 1) to "Pide permisos sensibles: ${asked.joinToString(", ") { DANGEROUS.getValue(it) }}"
            if (x.contains("usesCleartextTraffic=\"true\"")) signals += 1 to "Permite conexiones sin cifrar"
        }
        if (Regex("disable (?:play protect|antivirus|windows defender)|desactiva (?:play protect|el antivirus)", RegexOption.IGNORE_CASE).containsMatchIn(m.readme.orEmpty())) signals += 3 to "Pide desactivar la protección del dispositivo"
        val worst = signals.maxOfOrNull { it.first } ?: 0
        val level = when { worst >= 3 -> RiskLevel.HIGH; m.readme == null && m.manifest == null && m.releases == null && worst < 2 -> RiskLevel.INSUFFICIENT; worst >= 1 -> RiskLevel.REVIEW; m.readme == null -> RiskLevel.INSUFFICIENT; else -> RiskLevel.NONE }
        return RiskReport(level, signals.sortedByDescending { it.first }.map { it.second }, reviewed, pending)
    }
    fun meaning(permission: String) = DANGEROUS[permission]
}

/** Ficha técnica sin IA: solo lo que se puede leer en los datos y archivos del proyecto, diciendo de dónde sale cada cosa. */
object Facts {
    private val ANDROID = mapOf(21 to "5.0", 22 to "5.1", 23 to "6", 24 to "7", 25 to "7.1", 26 to "8", 27 to "8.1", 28 to "9", 29 to "10", 30 to "11", 31 to "12", 32 to "12L", 33 to "13", 34 to "14", 35 to "15", 36 to "16", 37 to "17")

    fun version(sdk: Int) = ANDROID[sdk] ?: if (sdk < 21) "anterior a 5" else "API $sdk"
    fun minSdk(gradle: String?): Int? = gradle?.let { Regex("minSdk(?:Version)?\\s*(?:=|\\()?\\s*\"?(\\d{2})").find(it) }?.groupValues?.get(1)?.toIntOrNull()

    fun of(m: Material, now: Long): List<Fact> {
        val p = m.project
        val readme = m.readme.orEmpty()
        val base = if (p.source == SourceId.GITHUB) "${p.url}/blob/HEAD" else p.url
        // No empieza ni acaba a mitad de palabra.
        fun whole(t: String, cutStart: Boolean, cutEnd: Boolean) = t.let { if (cutStart) "…" + it.substringAfter(' ') else it }.let { if (cutEnd) it.substringBeforeLast(' ') + "…" else it }
        fun quote(r: Regex): String? = r.find(readme)?.let { f ->
            // Solo su propia línea: lo que hay encima o debajo es otra cosa.
            val top = readme.lastIndexOf('\n', f.range.first) + 1; val bottom = readme.indexOf('\n', f.range.last).let { if (it < 0) readme.length else it }
            val a = maxOf(f.range.first - 60, top); val b = minOf(f.range.last + 70, bottom)
            InjectionGuard.clean(whole(readme.substring(a, b), a > top, b < bottom).replace(Regex("[\\s#*|>`]+"), " ").trim().trimStart('-', ' ')).text.clip(160)
        }
        fun said(label: String, r: Regex, missing: String = "No lo menciona") = quote(r)?.let { Fact(label, "«$it»", Origin.DECLARED, "$base/README.md") } ?: Fact(label, if (m.readme == null) "No pude leer su README" else missing, Origin.MISSING)
        return buildList {
            add(if (p.description.isNotEmpty()) Fact("Qué es", p.description, Origin.DECLARED, p.url) else Fact("Qué es", "No tiene descripción", Origin.MISSING))
            val tech = listOf(p.language) + deps(m.gradle.orEmpty())
            add(if (tech.any { it.isNotEmpty() }) Fact("Tecnologías", tech.filter { it.isNotEmpty() }.distinct().joinToString(", "), Origin.CONFIRMED, p.url) else Fact("Tecnologías", "La fuente no lo indica", Origin.MISSING))
            val c = Compatibility.of(p, m.releases.orEmpty())
            add(when { m.manifest != null -> Fact("Compatible con Android", "Sí: contiene una aplicación Android", Origin.CONFIRMED, base); m.releases.orEmpty().any { it.apks.isNotEmpty() } -> Fact("Compatible con Android", "Sí: publica una APK", Origin.CONFIRMED, "${p.url}/releases"); else -> Fact("Compatible con Android", "${c.level.label}. ${c.why}", if (c.level == Compatibility.Level.UNKNOWN) Origin.MISSING else Origin.ESTIMATED) })
            val min = minSdk(m.gradle)
            add(if (min != null) Fact("Android mínimo", "Android ${version(min)} (API $min)", Origin.CONFIRMED, base) else said("Android mínimo", Regex("(?i)android\\s*(?:\\d{1,2}(?:\\.\\d)?)\\s*(?:\\+|or (?:higher|later|above|newer)|o superior)"), "No lo indica"))
            val apks = m.releases.orEmpty().flatMap { it.apks }
            add(when { apks.any { it.name.contains("arm64", true) } || m.gradle?.contains("arm64-v8a") == true -> Fact("ARM64", "Sí", Origin.CONFIRMED, "${p.url}/releases"); apks.any { it.fitsArm64 } -> Fact("ARM64", "Probablemente: la APK no se limita a otra arquitectura", Origin.ESTIMATED); else -> Fact("ARM64", "No hay datos", Origin.MISSING) })
            add(said("Memoria RAM", Regex("(?i)\\b\\d{1,3}\\s?GB\\s*(?:of\\s*|de\\s*)?(?:V?RAM|memory|memoria)|V?RAM[^.\\n]{0,25}\\d{1,3}\\s?GB"), "No lo indica"))
            add(said("Root", Regex("(?i)(?:no|without|requires?|needs?|sin)\\s+root|root(?:ed)?\\s+(?:is\\s+)?(?:required|access|not)|magisk|shizuku"), "No lo menciona: probablemente no hace falta"))
            add(said("Funciona sin conexión", Regex("(?i)\\boffline\\b|sin conexi[oó]n|on-device|fully local|runs? locally")))
            add(said("Servicios externos", Regex("(?i)api[ _-]?key|openai|anthropic|requires? (?:an? )?(?:account|internet)|cloud service|firebase")))
            add(said("Suscripción o pagos", Regex("(?i)subscription|suscripci[oó]n|pro version|premium|in-app purchase|paid plan|free tier")))
            add(when { p.license.isEmpty() && m.licenseText == null -> Fact("Licencia", "No declara ninguna", Origin.CONFIRMED, p.url); p.license == "NOASSERTION" || p.license.isEmpty() -> Fact("Licencia", "Tiene un archivo de licencia que no es una de las conocidas", Origin.CONFIRMED, "$base/LICENSE"); else -> Fact("Licencia", "${p.license}. ${License.of(p.license).advice}", Origin.CONFIRMED, "$base/LICENSE") })
            add(when (p.source) { SourceId.GITHUB, SourceId.GITLAB, SourceId.CODEBERG -> Fact("Código fuente", "Público", Origin.CONFIRMED, p.url); SourceId.FDROID -> if (p.homepage.isNotEmpty()) Fact("Código fuente", "Público", Origin.CONFIRMED, p.homepage) else Fact("Código fuente", "F-Droid exige que sea abierto", Origin.DECLARED, p.url); else -> Fact("Código fuente", "La fuente no lo indica", Origin.MISSING) })
            val latest = m.releases?.firstOrNull { it.apks.isNotEmpty() }
            add(when { latest != null -> Fact("APK oficial", "${latest.tag}: ${latest.apks.take(3).joinToString(", ") { "${it.name} (${it.size / 1_048_576} MB)" }}", Origin.CONFIRMED, latest.url); p.source == SourceId.FDROID -> Fact("APK oficial", "En F-Droid", Origin.CONFIRMED, p.url); m.releases != null -> Fact("APK oficial", "No publica ninguna en sus versiones", Origin.CONFIRMED, "${p.url}/releases"); else -> Fact("APK oficial", "No miré sus publicaciones", Origin.MISSING) })
            add(p.pushedAt?.let { Fact("Última actualización", "Hace ${Ago.text(now - it)}", Origin.CONFIRMED, p.url) } ?: Fact("Última actualización", "La fuente no lo indica", Origin.MISSING))
            val asked = m.manifest?.let(Risk::permissions)
            add(when { asked == null -> Fact("Permisos", "No encontré su AndroidManifest.xml", Origin.MISSING); asked.isEmpty() -> Fact("Permisos", "No pide ninguno en su manifiesto principal", Origin.CONFIRMED, base); else -> Fact("Permisos", asked.take(14).joinToString(", ") { Risk.meaning(it) ?: it.lowercase().replace('_', ' ') }, Origin.CONFIRMED, base) })
            add(said("Política de privacidad", Regex("(?i)privacy policy|pol[ií]tica de privacidad|no (?:tracking|telemetry|analytics)|sin rastreo")))
        }
    }

    fun deps(gradle: String): List<String> = listOf("compose" to "Jetpack Compose", "room" to "Room", "retrofit" to "Retrofit", "ktor" to "Ktor", "hilt" to "Hilt", "mlkit" to "ML Kit", "tensorflow" to "TensorFlow Lite", "litert" to "LiteRT", "onnxruntime" to "ONNX Runtime", "llama" to "llama.cpp", "firebase" to "Firebase", "okhttp" to "OkHttp", "shizuku" to "Shizuku", "mediapipe" to "MediaPipe", "whisper" to "Whisper")
        .filter { gradle.contains(it.first, true) }.map { it.second }
}

/** Qué permite cada licencia, en pocas palabras. Orientación, no consejo legal. */
data class License(val open: Boolean, val copyleft: Boolean, val advice: String) {
    companion object {
        fun of(id: String): License = id.lowercase().let { l ->
            when {
                l.isEmpty() -> License(false, false, "Sin licencia no hay permiso para reutilizar su código")
                l.startsWith("mit") || l.startsWith("bsd") || l.startsWith("isc") || l.startsWith("unlicense") || l.startsWith("0bsd") || l.startsWith("cc0") || l.startsWith("zlib") -> License(true, false, "Permite reutilizarlo citando al autor")
                l.startsWith("apache") -> License(true, false, "Permite reutilizarlo citando al autor e indicando los cambios")
                l.startsWith("agpl") -> License(true, true, "Si usas su código, tu aplicación tendría que publicarse con la misma licencia, también si funciona como servicio")
                l.startsWith("lgpl") || l.startsWith("mpl") || l.startsWith("epl") -> License(true, true, "Permite usarlo como biblioteca; los cambios a su código se publican")
                l.startsWith("gpl") -> License(true, true, "Si usas su código, tu aplicación tendría que publicarse con la misma licencia")
                l == "noassertion" || l == "other" -> License(false, false, "Licencia propia: hay que leerla antes de usar su código")
                l.contains("cc-by-nc") || l.contains("non-commercial") || l.contains("noncommercial") -> License(false, false, "No permite uso comercial")
                l.contains("llama") || l.contains("gemma") || l.contains("qwen") -> License(false, false, "Licencia propia del modelo, con condiciones de uso")
                else -> License(false, false, "Revisa sus condiciones antes de usar su código")
            }
        }
    }
}
