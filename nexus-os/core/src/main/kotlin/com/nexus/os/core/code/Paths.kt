package com.nexus.os.core.code

import java.security.MessageDigest

/** Un error que se le puede enseñar al usuario y al modelo tal cual. */
class CodeException(message: String) : Exception(message)

internal fun fail(message: String): Nothing = throw CodeException(message)

/** Rutas dentro de un proyecto: siempre relativas, con «/» y sin forma de salir de él. */
object Paths {
    fun clean(raw: String): String {
        val p = raw.trim().removePrefix("./").trimEnd('/')
        if (p.isEmpty() || p == ".") fail("Falta la ruta del archivo")
        if (p.length > 400) fail("La ruta es demasiado larga")
        if (p.any { it.code < 32 || it == '\\' || it == '\u007f' }) fail("La ruta «${p.take(60)}» lleva caracteres no permitidos")
        if (p.startsWith("/") || p.startsWith("~") || Regex("^[A-Za-z]:").containsMatchIn(p)) fail("«$p» está fuera del proyecto: usa rutas relativas")
        val parts = p.split('/')
        if (parts.any { it == ".." }) fail("«$p» intenta salir del proyecto")
        if (parts.any { it.isEmpty() || it == "." || it.length > 200 }) fail("La ruta «$p» no es válida")
        if (parts.size > 40) fail("La ruta tiene demasiadas carpetas")
        if (parts.any { it.equals(".git", ignoreCase = true) }) fail("La carpeta .git no se toca")
        return p
    }

    fun ok(raw: String): Boolean = runCatching { clean(raw) }.isSuccess
    fun name(path: String) = path.substringAfterLast('/')
    fun folder(path: String) = path.substringBeforeLast('/', "")
    fun ext(path: String) = name(path).substringAfterLast('.', "").lowercase()
}

object Hash {
    fun of(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
    fun of(text: String): String = of(text.toByteArray())
    /** El identificador que usa Git: permite saber si un archivo cambió sin volver a descargarlo. */
    fun git(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").run { update("blob ${bytes.size}\u0000".toByteArray()); digest(bytes) }.hex()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}

/** Qué no se indexa, no se enseña a la IA y no se publica. */
class Exclusions(custom: List<String> = emptyList()) {
    private val rules = custom.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map(::glob)

    /** Lo que no aporta al entender un proyecto. Se puede abrir a mano. */
    fun ignored(path: String): Boolean {
        val parts = path.split('/'); val name = parts.last().lowercase()
        return parts.dropLast(1).any { it.lowercase() in FOLDERS } || name in GENERATED || GENERATED_END.any(name::endsWith) || Paths.ext(path) in BINARY || rules.any { it.containsMatchIn(path) }
    }

    fun folderIgnored(name: String) = name.lowercase() in FOLDERS

    companion object {
        val FOLDERS = setOf("node_modules", "build", "dist", "out", "target", ".git", ".gradle", ".idea", ".vscode", "__pycache__", ".venv", "venv", "env", ".cache", ".next", ".nuxt", ".dart_tool", ".pytest_cache", ".mypy_cache", ".tox", "pods", "vendor", "coverage", "bower_components", ".svn", ".hg", ".kotlin", ".cxx", "deriveddata", ".parcel-cache", ".turbo", ".terraform")
        private val GENERATED = setOf("package-lock.json", "yarn.lock", "pnpm-lock.yaml", "poetry.lock", "cargo.lock", "composer.lock", "gemfile.lock", "pubspec.lock", "go.sum", ".ds_store", "thumbs.db", "gradle-wrapper.jar")
        private val GENERATED_END = listOf(".min.js", ".min.css", ".map", ".g.dart", ".freezed.dart", ".pb.go", ".generated.kt", ".bundle.js", ".tsbuildinfo")
        val IMAGES = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "avif")
        val BINARY = IMAGES + setOf("mp3", "wav", "ogg", "flac", "m4a", "mp4", "mkv", "webm", "mov", "avi", "zip", "gz", "tgz", "bz2", "xz", "7z", "rar", "tar", "jar", "aar", "apk", "aab", "dex", "class", "so", "dll", "exe", "bin", "o", "a", "lib", "pyc", "pyo", "wasm", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "ttf", "otf", "woff", "woff2", "eot", "db", "sqlite", "sqlite3", "gguf", "onnx", "tflite", "pt", "pth", "safetensors", "psd", "iso", "dmg", "keystore", "jks", "p12", "pfx", "kdbx")

        private val SECRET_NAMES = setOf("id_rsa", "id_dsa", "id_ecdsa", "id_ed25519", ".netrc", ".npmrc", ".pypirc", ".git-credentials", ".htpasswd", "credentials", "credentials.json", "client_secret.json", "keystore.properties", "signing.properties", "key.properties", "local.properties", "secrets.json", "secrets.yml", "secrets.yaml", "secrets.toml", "secrets.properties", "clave.txt", "terraform.tfstate", "google-services.json", "googleservice-info.plist", "serviceaccountkey.json", "master.key")
        private val SECRET_EXT = setOf("jks", "keystore", "p12", "pfx", "pem", "key", "p8", "kdbx", "gpg", "asc", "ppk", "mobileprovision", "cer", "crt", "der")

        /** Claves, credenciales y firmas: no salen del teléfono ni hacia la IA ni hacia GitHub. */
        fun secret(path: String): Boolean {
            val parts = path.lowercase().split('/'); val n = parts.last()
            if (n == ".env" || n.startsWith(".env.") && n.substringAfter(".env.") !in setOf("example", "sample", "template", "dist", "defaults")) return true
            if (n.endsWith(".env") && n != ".env.example") return true
            // La sesión de un bot de WhatsApp vale tanto como su contraseña.
            if (n == "creds.json" || parts.dropLast(1).any { it.startsWith("auth_info") || "baileys_auth" in it } || Regex("^(pre-key|session|sender-key|app-state-sync-(key|version)|lid-mapping|device-list|tctoken|identity-key)-.+\\.json$").matches(n)) return true
            return n in SECRET_NAMES || Paths.ext(n) in SECRET_EXT || parts.dropLast(1).any { it in setOf(".ssh", ".aws", ".gnupg") } || Regex("^(service[-_]?account|firebase-adminsdk).*\\.json$").matches(n)
        }

        internal fun glob(g: String): Regex {
            val anywhere = '/' !in g.trimEnd('/'); val folder = g.endsWith("/"); val b = StringBuilder(if (anywhere) "(^|/)" else "^")
            var i = 0; val s = g.trimEnd('/').removePrefix("/")
            while (i < s.length) { when { s.startsWith("**/", i) -> { b.append("(.*/)?"); i += 2 }; s.startsWith("**", i) -> { b.append(".*"); i++ }; s[i] == '*' -> b.append("[^/]*"); s[i] == '?' -> b.append("[^/]"); else -> b.append(Regex.escape(s[i].toString())) }; i++ }
            return Regex(b.append(if (folder) "/" else "(/|$)").toString())
        }
    }
}

/** Oculta secretos escritos dentro del código. Más prudente que el ocultador del chat: no toca números ni nombres de variables. */
object CodeRedactor {
    const val MARK = "[SECRETO" + "-OCULTO]"
    private val BLOCK = Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)")
    private val TOKENS = Regex("\\b(?:ghp_|gho_|ghs_|ghu_|ghr_|github_pat_|glpat-|xox[abprs]-|sk-|sk_live_|rk_live_|pk_live_|hf_|npm_|ou-|AIza|AKIA|ASIA|ya29\\.|SG\\.)[A-Za-z0-9_\\-.]{12,}|\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{5,}")
    private val ASSIGN = Regex("(?i)([A-Za-z0-9_.\\-]*(?:password|passwd|contrasena|contraseña|secret|api[_-]?key|access[_-]?key|private[_-]?key|auth[_-]?token|access[_-]?token|client[_-]?secret|service_role)[A-Za-z0-9_\\-]*[\"']?\\s*(?:=>|[:=])\\s*)([\"'`])([^\"'`\\s$<{}]{8,})\\2")
    private val URL = Regex("([a-z][a-z0-9+.-]*://[^\\s:/@\"']+:)([^\\s@/\"'$\\{]{3,})(@)")
    private val PLACEHOLDER = Regex("(?i)^(x+|\\*+|your.*|tu[-_].*|example.*|ejemplo.*|changeme.*|placeholder.*|test.*|dummy.*|none|null|undefined|process\\.env.*)$")

    fun redact(text: String): String {
        var s = BLOCK.replace(text, MARK)
        s = TOKENS.replace(s, MARK)
        s = ASSIGN.replace(s) { m -> if (PLACEHOLDER.matches(m.groupValues[3])) m.value else m.groupValues[1] + m.groupValues[2] + MARK + m.groupValues[2] }
        return URL.replace(s) { it.groupValues[1] + MARK + it.groupValues[3] }
    }

    /** Líneas con algo que parece un secreto, empezando en 1. */
    fun lines(text: String): List<Int> = if (redact(text) == text) emptyList() else {
        val out = text.lines().mapIndexedNotNull { i, l -> if (redact(l) != l) i + 1 else null }.toMutableList()
        BLOCK.findAll(text).forEach { m -> out += text.substring(0, m.range.first).count { it == '\n' } + 1 }
        out.distinct().sorted()
    }
}
