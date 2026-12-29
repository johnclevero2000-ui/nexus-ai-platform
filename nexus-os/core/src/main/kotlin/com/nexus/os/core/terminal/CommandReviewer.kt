package com.nexus.os.core.terminal

enum class Risk(val label: String) { LOW("Bajo"), MEDIUM("Medio"), HIGH("Alto") }

sealed interface Review {
    data class Accepted(val program: String, val args: List<String>, val risk: Risk, val explanation: String) : Review
    data class Rejected(val reason: String) : Review
}

/**
 * Revisa una orden antes de ofrecerla al usuario. Nunca pasa por un intérprete: se ejecuta un programa de la lista con
 * sus argumentos separados, así que tuberías, redirecciones y sustituciones no existen. Aprobar aquí no ejecuta nada:
 * después hace falta que el usuario pulse «Ejecutar».
 */
object CommandReviewer {
    private class Rule(val risk: Risk, val explanation: String)

    private val READ = setOf("ls", "cat", "pwd", "head", "tail", "wc", "grep", "find", "echo", "date", "df", "du", "uname", "whoami", "file", "sort", "diff", "tree")
    private val PROTECTED = Regex("(^|/)(\\.ssh|\\.gnupg|\\.netrc|\\.git-credentials|\\.env(\\..*)?|\\.termux|\\.aws|\\.npmrc|\\.pypirc)(/|$)")

    fun review(line: String): Review {
        val argv = split(line.trim()) ?: return Review.Rejected("Contiene comillas sin cerrar o símbolos de shell (; | & > < ` $), que no se admiten")
        if (argv.isEmpty()) return Review.Rejected("No hay ninguna orden")
        val program = argv[0]
        val args = argv.drop(1)
        if (args.any { PROTECTED.containsMatchIn(it) }) return Review.Rejected("Toca archivos con claves o contraseñas")
        if (args.any { it.startsWith("/data/") && !it.startsWith(HOME) || it.startsWith("/system") || it.startsWith("/proc") || it.startsWith("/dev") }) {
            return Review.Rejected("Toca rutas del sistema")
        }
        val rule = when (program) {
            in READ -> read(program, args)
            "mkdir", "touch" -> Rule(Risk.LOW, "Crea archivos o carpetas")
            "cp" -> Rule(Risk.MEDIUM, "Copia archivos; puede reemplazar el destino")
            "mv" -> Rule(Risk.MEDIUM, "Mueve o renombra archivos; puede reemplazar el destino")
            "rm" -> remove(args)
            "git" -> git(args)
            "python", "python3" -> python(args)
            "node" -> node(args)
            "pip", "pip3" -> packages(args, setOf("list", "show", "freeze", "--version"), setOf("install", "uninstall"), "Python")
            "pkg" -> packages(args, setOf("list-installed", "search", "show", "list-all"), setOf("install", "upgrade", "update", "uninstall"), "Termux")
            "npm" -> packages(args, setOf("ls", "view", "outdated", "--version"), setOf("install", "ci", "init", "test", "start", "run", "uninstall"), "Node")
            else -> null
        } ?: return Review.Rejected("«$program» o esa forma de usarlo no está en la lista de órdenes permitidas")
        return Review.Accepted(program, args, rule.risk, rule.explanation)
    }

    private fun read(program: String, args: List<String>): Rule? {
        if (program == "find" && args.any { it.startsWith("-exec") || it.startsWith("-ok") || it == "-delete" || it.startsWith("-fprint") || it == "-fls" }) return null
        if (program == "sort" && args.any { it.startsWith("-o") || it.startsWith("--output") || it.startsWith("--compress") }) return null
        if (program == "tree" && args.any { it == "-o" }) return null
        if (program == "file" && args.any { it.startsWith("-C") || it == "--compile" }) return null
        if (program == "date" && args.any { it.startsWith("-s") || it.startsWith("--set") }) return null
        return Rule(Risk.LOW, "Solo consulta información")
    }

    private fun remove(args: List<String>): Rule? {
        val targets = args.filterNot { it.startsWith("-") }
        val dangerous = targets.isEmpty() || targets.any { t ->
            val clean = t.trimEnd('/')
            clean.isEmpty() || clean in setOf(".", "..", "~", "*", "~/storage", "/sdcard", "/storage", HOME) || ".." in clean.split('/') || clean.startsWith("/storage/emulated") && clean.count { it == '/' } <= 3
        }
        return if (dangerous) null else Rule(Risk.HIGH, "Borra para siempre: ${targets.joinToString(", ")}. No se puede deshacer")
    }

    private fun git(args: List<String>): Rule? {
        val sub = args.firstOrNull() ?: return null
        // Opciones de git que pueden lanzar otros programas.
        val launchers = args.any { a ->
            a == "-c" || a.startsWith("--config") || a.startsWith("--exec") || a.startsWith("--upload-pack") || a.startsWith("--receive-pack") ||
                a.startsWith("--ext-diff") || a.startsWith("--template") || a.startsWith("ext::") || a.startsWith("--open-files-in-pager") || a.startsWith("--output") ||
                (sub == "clone" && a == "-u")
        }
        if (launchers) return null
        return when (sub) {
            "status", "log", "diff", "show", "branch", "remote", "--version" -> Rule(Risk.LOW, "Consulta el repositorio")
            "add", "commit", "init", "switch", "checkout", "stash", "restore", "merge", "tag" -> Rule(Risk.MEDIUM, "Modifica el repositorio de tu teléfono")
            "clone", "pull", "fetch" -> Rule(Risk.MEDIUM, "Descarga código de internet")
            "push" -> Rule(Risk.HIGH, "Publica tus cambios en el servidor remoto")
            else -> null
        }
    }

    private fun python(args: List<String>): Rule? = when {
        args == listOf("--version") || args == listOf("-V") -> Rule(Risk.LOW, "Muestra la versión de Python")
        args.firstOrNull() == "-m" && args.getOrNull(1) in setOf("venv", "unittest", "pytest", "json.tool", "py_compile") -> Rule(Risk.MEDIUM, "Ejecuta la herramienta ${args[1]} de Python")
        args.firstOrNull()?.let { !it.startsWith("-") && it.endsWith(".py") } == true -> Rule(Risk.HIGH, "Ejecuta el programa ${args[0]}. Revisa su contenido antes")
        else -> null
    }

    private fun node(args: List<String>): Rule? = when {
        args == listOf("--version") || args == listOf("-v") -> Rule(Risk.LOW, "Muestra la versión de Node")
        args.firstOrNull()?.let { !it.startsWith("-") && Regex(".*\\.[cm]?js$").matches(it) } == true -> Rule(Risk.HIGH, "Ejecuta el programa ${args[0]}. Revisa su contenido antes")
        else -> null
    }

    private fun packages(args: List<String>, read: Set<String>, write: Set<String>, name: String): Rule? = when (args.firstOrNull()) {
        in read -> Rule(Risk.LOW, "Consulta paquetes de $name")
        in write -> Rule(Risk.HIGH, "Instala, quita o ejecuta código de paquetes de $name")
        else -> null
    }

    /** Separa argumentos respetando comillas. Null ante cualquier símbolo que solo tendría sentido en un intérprete. */
    internal fun split(line: String): List<String>? {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var open = false
        for (c in line) {
            when {
                quote != null -> if (c == quote) quote = null else if (c == '\n' || (quote == '"' && c in "$`\\")) return null else cur.append(c)
                c == '"' || c == '\'' -> { quote = c; open = true }
                c in ";|&><`$\\\n\r(){}" -> return null
                c.isWhitespace() -> if (open || cur.isNotEmpty()) { out += cur.toString(); cur.clear(); open = false }
                else -> cur.append(c)
            }
        }
        if (quote != null) return null
        if (open || cur.isNotEmpty()) out += cur.toString()
        return out
    }

    const val HOME = "/data/data/com.termux/files/home"
}
