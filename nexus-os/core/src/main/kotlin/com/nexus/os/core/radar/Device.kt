package com.nexus.os.core.radar

import com.nexus.os.core.util.lower
import com.nexus.os.core.util.fold

/** Semáforo de compatibilidad. Va aparte del riesgo y de la puntuación. */
enum class Light(val label: String, val detail: String) {
    GREEN("Compatible", "Cumple los requisitos que se pudieron comprobar"), YELLOW("Posible, con limitaciones", "Falta comprobar algo o necesita algo más"), RED("Incompatible", "Incumple un requisito conocido"), GRAY("Información insuficiente", "No hay datos para decidir"),
}

/** Lo que Android dice de este teléfono. Null = no lo dice. */
data class DeviceProfile(
    val model: String, val sdk: Int, val android: String, /** Bytes que Android declara, algo menos que los anunciados. */ val ram: Long, val ramFree: Long?, val abis: List<String>, val soc: String, val cores: Int, val storageFree: Long?, val features: List<String> = emptyList(),
) {
    val ramText get() = gb(ram)
    /** La capacidad que se anuncia: 7,3 GB declarados son un teléfono de 8. */
    val ramClass get() = listOf(2, 3, 4, 6, 8, 12, 16, 24, 32).minBy { kotlin.math.abs(it - ram / 1e9 * 1.04) }
}

fun gb(bytes: Long): String = if (bytes >= 1_000_000_000) "%.1f GB".format(java.util.Locale.US, bytes / 1e9).replace('.', ',').replace(",0 ", " ") else if (bytes >= 1_000_000) "${bytes / 1_000_000} MB" else "${(bytes + 999) / 1_000} KB"

data class Check(val label: String, val value: String, val light: Light, val origin: Origin)
data class Fit(val light: Light, val why: String, val checks: List<Check>)

/** ¿Funcionará esta aplicación en este teléfono? Verde solo si se leyó la propia APK, o su código, y cumple. */
object AppFit {
    private fun r(p: String) = Regex("(?<![a-z0-9])(?:$p)(?![a-z0-9])")
    private val ROOT = r("magisk|kernelsu|xposed|lsposed|requires? root|root required|root access required|needs? root|rooted (?:device|phone|android)|root only|necesita root|requiere root")
    private val NO_ROOT = r("no root|without root|rootless|non root|sin root|no need (?:for|to) root|root is not required|root not required|doesn t (?:need|require) root")
    private val SHIZUKU = r("shizuku"); private val ADB = r("adb|wireless debugging"); private val TERMUX = r("termux"); private val OFFLINE = r("offline|on device|fully local|runs? locally|no internet|sin conexion")
    private val API = r("api keys?|openai|anthropic|gemini api|requires? (?:an? )?(?:account|internet)|cloud service|firebase")

    fun needsRoot(text: String): Boolean = text.fold().replace(Regex("[-.'’]"), " ").let { ROOT.containsMatchIn(it) && !NO_ROOT.containsMatchIn(it) }

    fun of(d: DeviceProfile, p: Project, releases: List<Release>?, apk: ApkInfo? = null, readme: String = "", minSdk: Int? = null): Fit {
        val t = (p.text + " " + readme.take(12_000).fold()).replace(Regex("[-.'’]"), " ")
        val inReadme = readme.isNotEmpty()
        val checks = mutableListOf<Check>()
        fun add(label: String, value: String, light: Light, origin: Origin) { checks += Check(label, value, light, origin) }
        val apks = releases.orEmpty().flatMap { it.apks }
        val android = Compatibility.of(p, releases.orEmpty())
        val fdroid = p.source == SourceId.FDROID

        add("APK", when { apk != null -> "Sí: ${apk.packageName.ifEmpty { "leída" }}"; apks.isNotEmpty() -> "Sí, en sus publicaciones"; fdroid -> "Sí, en F-Droid"; releases != null -> "No publica ninguna"; else -> "Todavía no lo miré" }, if (apks.isNotEmpty() || fdroid || apk != null) Light.GREEN else Light.GRAY, if (releases != null || fdroid || apk != null) Origin.CONFIRMED else Origin.MISSING)
        val min = apk?.minSdk ?: minSdk
        add("Android mínimo", min?.let { "Android ${Facts.version(it)} (API $it). Tú tienes ${d.android}" } ?: "No se sabe", if (min == null) Light.GRAY else if (min <= d.sdk) Light.GREEN else Light.RED, if (min == null) Origin.MISSING else Origin.CONFIRMED)
        val names = apks.filter { !it.fitsArm64 }
        when {
            apk != null -> { val ok = apk.abis.isEmpty() || apk.abis.any { it in d.abis }; add("Arquitectura", if (apk.abis.isEmpty()) "Sirve para todas: no lleva código nativo" else apk.abis.joinToString(", ") + if (ok) "" else ". Tu teléfono usa ${d.abis.firstOrNull()}", if (ok) Light.GREEN else Light.RED, Origin.CONFIRMED) }
            apks.isNotEmpty() && names.size == apks.size -> add("Arquitectura", "Sus APK son para otra arquitectura, según su nombre", Light.RED, Origin.ESTIMATED)
            apks.isNotEmpty() -> add("Arquitectura", if (apks.any { it.name.contains("arm64", true) }) "ARM64, según el nombre del archivo" else "Sin comprobar: analiza la APK", Light.GRAY, Origin.ESTIMATED)
            else -> add("Arquitectura", "No se sabe", Light.GRAY, Origin.MISSING)
        }
        val size = apk?.size ?: apks.filter { it.fitsArm64 }.maxOfOrNull { it.size }?.takeIf { it > 0 }
        size?.let { s -> val room = d.storageFree; add("Espacio", "La APK ocupa ${gb(s)}; instalada, más" + (room?.let { ". Tienes libres ${gb(it)}" } ?: ""), if (room == null) Light.GRAY else if (room > s * 4) Light.GREEN else if (room > s * 2) Light.YELLOW else Light.RED, Origin.CONFIRMED) }

        val noRoot = NO_ROOT.containsMatchIn(t); val root = !noRoot && ROOT.containsMatchIn(t)
        add("Root", if (noRoot) "Dice que no hace falta" else if (root) "Parece que lo necesita" else if (inReadme) "No lo menciona" else "No lo menciona en su descripción", if (root) Light.RED else if (noRoot || inReadme) Light.GREEN else Light.GRAY, if (noRoot || root) Origin.DECLARED else Origin.MISSING)
        fun needs(label: String, r: Regex, note: String) { if (r.containsMatchIn(t)) add(label, note, Light.YELLOW, Origin.DECLARED) }
        needs("Shizuku", SHIZUKU, "Lo menciona: quizá haya que instalarlo y activarlo"); needs("ADB", ADB, "Lo menciona: quizá haga falta un ordenador o la depuración inalámbrica"); needs("Termux", TERMUX, "Lo menciona: quizá funcione dentro de Termux")
        if (OFFLINE.containsMatchIn(t)) add("Sin conexión", "Dice que funciona sin internet", Light.GREEN, Origin.DECLARED)
        if (API.containsMatchIn(t)) add("Servicios externos", "Menciona una clave, una cuenta o un servicio en la nube", Light.YELLOW, Origin.DECLARED)
        apk?.let { a -> val special = a.permissions.filter { Risk.meaning(it) != null }; add("Permisos especiales", special.joinToString(", ") { Risk.meaning(it)!! }.ifEmpty { "Ninguno sensible" }, if (special.isEmpty()) Light.GREEN else Light.YELLOW, Origin.CONFIRMED) }

        val hard = checks.firstOrNull { it.light == Light.RED }
        val installable = apk != null || fdroid || min != null && apks.isNotEmpty()
        val soft = checks.filter { it.light == Light.YELLOW && it.label in setOf("Shizuku", "ADB", "Termux", "Espacio") }
        return when {
            hard != null -> Fit(Light.RED, "${hard.label}: ${hard.value.lower()}", checks)
            installable && soft.isEmpty() -> Fit(Light.GREEN, if (apk != null) "Leí su APK: vale para tu Android y tu procesador" else if (fdroid) "Está en F-Droid" else "Publica una APK para tu versión de Android", checks)
            installable -> Fit(Light.YELLOW, soft.joinToString(". ") { "${it.label}: ${it.value.lower()}" }, checks)
            android.level == Compatibility.Level.NO -> Fit(Light.RED, android.why, checks)
            apks.isNotEmpty() -> Fit(Light.YELLOW, "Publica una APK, pero no comprobé sus requisitos", checks)
            android.level == Compatibility.Level.YES || android.level == Compatibility.Level.PARTIAL -> Fit(Light.YELLOW, android.why + if (releases != null) ", pero no publica una APK" else "", checks)
            else -> Fit(Light.GRAY, "No dice en qué sistemas funciona", checks)
        }
    }
}

/** Memoria que pediría un modelo. Son estimaciones y se dice con qué se hicieron; la velocidad no se estima: habría que medirla. */
data class ModelNeed(val weights: Long, val engine: Long, val kv: Long, val context: Int, /** Lo que puede usar una aplicación sin que Android empiece a cerrar cosas. */ val budget: Long) { val total get() = weights + engine + kv; val margin get() = budget - total }

object ModelFit {
    /** Arquitecturas que llama.cpp sabe ejecutar, por los nombres que usan los GGUF. */
    private val LLAMA = setOf("llama", "llama4", "qwen2", "qwen3", "qwen2moe", "qwen3moe", "qwen2vl", "qwen3vl", "gemma", "gemma2", "gemma3", "gemma3n", "phi2", "phi3", "phimoe", "mistral3", "deepseek", "deepseek2", "granite", "granitemoe", "granitehybrid", "falcon", "falcon-h1", "smollm3", "lfm2", "olmo2", "stablelm", "glm4", "minicpm", "minicpm3", "nemotron", "exaone", "exaone4", "starcoder2", "command-r", "cohere2", "bert", "nomic-bert", "gpt-oss", "hunyuan-dense", "ernie4_5", "internlm2", "bitnet", "mamba", "rwkv7", "qwen35")
    const val CONTEXT = 4_096

    /**
     * Bytes de caché por cada token de contexto. Depende de las capas y del ancho del modelo, que casi nunca vienen en la ficha: se toma el
     * caso más caro entre los modelos conocidos de ese tamaño, con valores de 16 bits.
     */
    fun kvPerToken(params: Long): Long = when { params <= 700_000_000 -> 24_000L; params <= 1_800_000_000 -> 58_000L; params <= 2_600_000_000 -> 107_000L; params <= 4_800_000_000 -> 150_000L; params <= 9_500_000_000 -> 180_000L; params <= 16_000_000_000 -> 220_000L; else -> 270_000L }

    fun need(d: DeviceProfile, file: Long, params: Long?, context: Int = CONTEXT): ModelNeed {
        // Sin saber los parámetros, se deducen del archivo como si fuera de cuatro bits: el caso más exigente para la caché.
        val n = params ?: (file * 8 / 4.5).toLong()
        return ModelNeed(file, 250_000_000L + file / 12, kvPerToken(n) * context, context, budget(d))
    }
    /** Android, los servicios de Samsung y las aplicaciones abiertas se quedan con unos 3,2 GB en un teléfono de 8. */
    fun budget(d: DeviceProfile): Long = (d.ram - 3_200_000_000L).coerceAtLeast(d.ram / 3)

    fun engine(m: ModelInfo, f: ModelFile): Pair<String, Boolean> = when (f.format) {
        "GGUF" -> if (m.architecture.isEmpty() || m.architecture in LLAMA) "llama.cpp, por ejemplo en Termux" to true else "llama.cpp, si su versión ya admite «${m.architecture}»" to false
        "LiteRT" -> "LiteRT-LM o MediaPipe, de Google" to true
        "ONNX" -> "ONNX Runtime, con una aplicación hecha para este modelo" to false
        "ExecuTorch" -> "ExecuTorch, con una aplicación hecha para este modelo" to false
        else -> "Ninguno directo en Android: habría que convertirlo" to false
    }

    fun of(d: DeviceProfile, m: ModelInfo, f: ModelFile, context: Int = CONTEXT): Fit {
        val size = f.size ?: return Fit(Light.GRAY, "Todavía no consulté el tamaño de sus archivos", emptyList())
        val ctx = m.context?.let { minOf(it, context) } ?: context
        val n = need(d, size, m.params, ctx)
        val (engine, ready) = engine(m, f)
        val memory = when { n.total <= n.budget * 0.6 -> Light.GREEN; n.total <= n.budget -> Light.YELLOW; else -> Light.RED }
        val room = d.storageFree
        val space = if (room == null) Light.GRAY else if (room > size + 3_000_000_000L) Light.GREEN else if (room > size) Light.YELLOW else Light.RED
        val checks = listOf(
            Check("Pesos del modelo", "${gb(n.weights)}: el tamaño real del archivo", Light.GREEN, Origin.CONFIRMED), Check("Motor de ejecución", "Unos ${gb(n.engine)} más", Light.GREEN, Origin.ESTIMATED),
            Check("Memoria de la conversación", "Unos ${gb(n.kv)} para $ctx tokens de contexto", Light.GREEN, Origin.ESTIMATED), Check("Total", "Unos ${gb(n.total)}. En tu teléfono de ${d.ramClass} GB, una aplicación puede usar unos ${gb(n.budget)} sin ahogar a Android", memory, Origin.ESTIMATED),
            Check("Espacio", "Necesita ${gb(size)}" + (room?.let { ". Tienes libres ${gb(it)}" } ?: ""), space, Origin.CONFIRMED), Check("Motor compatible", engine, if (ready) Light.GREEN else Light.YELLOW, Origin.ESTIMATED),
            Check("Permiso para descargar", if (m.gated) "Hay que aceptar sus condiciones con una cuenta de Hugging Face" else "Abierto", if (m.gated) Light.YELLOW else Light.GREEN, Origin.CONFIRMED),
            Check("Velocidad", "No la sé: solo se conoce midiéndola en tu teléfono", Light.GRAY, Origin.MISSING),
        )
        // Muchos repositorios traen piezas sueltas (un tokenizador, una cabecera): que una pieza quepa no dice nada del modelo.
        val piece = f.format in setOf("LiteRT", "ONNX", "ExecuTorch") && m.params == null
        val worst = checks.filter { it.light != Light.GRAY }.maxBy { it.light.let { l -> if (l == Light.RED) 2 else if (l == Light.YELLOW) 1 else 0 } }
        val light = if (piece && worst.light != Light.RED) Light.YELLOW else if (f.format == "Safetensors" || f.format == "PyTorch") (if (worst.light == Light.RED) Light.RED else Light.YELLOW) else worst.light
        val why = when (light) {
            Light.GREEN -> "Cabe con margen: pide unos ${gb(n.total)} de memoria"
            Light.RED -> if (memory == Light.RED) "Pide unos ${gb(n.total)} de memoria: no cabe en ${d.ramClass} GB" else "No tienes espacio para guardarlo"
            else -> if (piece) "El archivo cabe, pero no sé si es el modelo entero o solo una pieza" else if (memory == Light.YELLOW) "Muy justo: pide unos ${gb(n.total)} de memoria. Android podría cerrarlo" else if (!ready) engine else "${worst.label}: ${worst.value.lower()}"
        }
        return Fit(light, why, checks)
    }

    /** El mejor resultado entre los archivos del modelo, con el archivo que lo consigue. */
    fun best(d: DeviceProfile, m: ModelInfo, context: Int = CONTEXT): Pair<ModelFile?, Fit> {
        val sized = m.files.filter { !it.projector && it.size != null && it.format != "" }
        if (sized.isEmpty()) return null to guess(d, m)
        // Los que no necesitan conversión, primero; entre iguales, el más grande, que conserva más calidad.
        val rated = sized.map { it to of(d, m, it, context) }
        fun rank(l: Light) = when (l) { Light.GREEN -> 3; Light.YELLOW -> 2; Light.GRAY -> 1; Light.RED -> 0 }
        return rated.maxWith(compareBy({ rank(it.second.light) }, { it.first.size!! })).let { it.first to it.second }
    }

    /** Sin tamaños todavía: solo se descarta lo imposible. Nunca verde. */
    private fun guess(d: DeviceProfile, m: ModelInfo): Fit {
        val p = m.params ?: return Fit(Light.GRAY, "No indica su tamaño", emptyList())
        // Ni con dos bits y medio por parámetro cabría.
        val least = (p * 2.5 / 8).toLong()
        val origin = if (m.paramsMeasured) Origin.CONFIRMED else Origin.DECLARED
        val check = Check("Parámetros", ModelInfo.count(p) + if (m.paramsMeasured) "" else ", según su nombre", Light.GRAY, origin)
        return if (least > budget(d)) Fit(Light.RED, "Con ${ModelInfo.count(p)} de parámetros no cabe en ${d.ramClass} GB ni muy comprimido", listOf(check.copy(light = Light.RED)))
        else Fit(Light.GRAY, "Podría caber según sus parámetros. Falta ver el tamaño de sus archivos", listOf(check))
    }
}
