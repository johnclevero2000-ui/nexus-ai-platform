package com.nexus.os.core.code

enum class SymbolKind(val label: String) { CLASS("Clase"), INTERFACE("Interfaz"), OBJECT("Objeto"), ENUM("Enumeración"), FUNCTION("Función"), METHOD("Método"), CONSTANT("Constante"), TABLE("Tabla"), HEADING("Título"), SELECTOR("Selector"), ELEMENT("Elemento") }

/** Líneas empezando en 1. [end] incluye el cuerpo. */
data class Symbol(val name: String, val kind: SymbolKind, val line: Int, val end: Int, val signature: String, val parent: String = "")

/** Lo que se sabe de un archivo sin volver a leerlo. */
class Outline(val symbols: List<Symbol>, val imports: List<String>, val words: Set<String>, val lines: Int, val entry: Boolean, val test: Boolean)

/** Saca clases, funciones e importaciones sin ejecutar ni compilar nada. Es aproximado: no resuelve tipos. */
object Outliner {
    private class Rule(val kind: SymbolKind, pattern: String, val group: Int = 1) { val regex = Regex(pattern) }
    private const val MOD = "(?:@\\w+(?:\\([^)]*\\))?\\s+)*(?:(?:public|private|protected|internal|static|final|abstract|open|override|suspend|inline|sealed|data|export|default|async|const|lateinit|external|operator|infix|tailrec|synchronized|native|inner|value|annotation|actual|expect|declare|partial|readonly|pub(?:\\([a-z]+\\))?|unsafe|extern|virtual|constexpr|explicit|factory|late|covariant|base|mixin)\\s+)*"
    private val COMMON = listOf(Rule(SymbolKind.ENUM, "^\\s*${MOD}enum(?:\\s+class)?\\s+(\\w+)"), Rule(SymbolKind.INTERFACE, "^\\s*$MOD(?:fun\\s+)?(?:interface|trait|protocol)\\s+(\\w+)"), Rule(SymbolKind.CLASS, "^\\s*$MOD(?:class|struct|record|union|mixin|extension)\\s+(\\w+)"))
    private val RULES: Map<Lang, List<Rule>> = mapOf(
        Lang.KOTLIN to COMMON + listOf(Rule(SymbolKind.OBJECT, "^\\s*$MOD(?:companion\\s+)?object\\s+(\\w+)"), Rule(SymbolKind.FUNCTION, "^\\s*${MOD}fun\\s+(?:<[^>]+>\\s*)?(?:[\\w<>?,. ]+\\.)?`?(\\w[\\w ]*)`?\\s*\\("), Rule(SymbolKind.CONSTANT, "^(?:\\s{0,4})${MOD}(?:val|var|typealias)\\s+(?:[\\w<>?]+\\.)?(\\w+)")),
        Lang.JAVA to COMMON + listOf(Rule(SymbolKind.FUNCTION, "^\\s*$MOD(?:<[^>]+>\\s*)?(?!return|new|else|throw|if|for|while|switch|catch|package|import)[\\w<>\\[\\],.? ]+\\s+(\\w+)\\s*\\([^;]*(?:\\{|$|throws)")),
        Lang.PYTHON to listOf(Rule(SymbolKind.CLASS, "^\\s*class\\s+(\\w+)"), Rule(SymbolKind.FUNCTION, "^\\s*(?:async\\s+)?def\\s+(\\w+)"), Rule(SymbolKind.CONSTANT, "^([A-Z][A-Z0-9_]{2,})\\s*(?::[^=]+)?=")),
        Lang.JAVASCRIPT to JS, Lang.TYPESCRIPT to JS + listOf(Rule(SymbolKind.INTERFACE, "^\\s*(?:export\\s+)?(?:declare\\s+)?(?:interface|type)\\s+(\\w+)"), Rule(SymbolKind.ENUM, "^\\s*(?:export\\s+)?(?:const\\s+)?enum\\s+(\\w+)")),
        Lang.DART to COMMON + listOf(Rule(SymbolKind.FUNCTION, "^\\s*$MOD(?!return|new|else|await|throw|if|for|while|switch|catch|import|case)(?:[\\w<>?,\\[\\]]+\\s+)(\\w+)\\s*\\([^;]*(?:\\{|=>|async|$)")),
        Lang.GO to listOf(Rule(SymbolKind.INTERFACE, "^type\\s+(\\w+)\\s+interface"), Rule(SymbolKind.CLASS, "^type\\s+(\\w+)"), Rule(SymbolKind.METHOD, "^func\\s+\\([^)]*\\)\\s*(\\w+)"), Rule(SymbolKind.FUNCTION, "^func\\s+(\\w+)")),
        Lang.RUST to COMMON + listOf(Rule(SymbolKind.OBJECT, "^\\s*(?:unsafe\\s+)?impl(?:<[^>]*>)?\\s+(?:[\\w:<>, ]+\\s+for\\s+)?(\\w+)"), Rule(SymbolKind.FUNCTION, "^\\s*${MOD}fn\\s+(\\w+)")),
        Lang.C to C, Lang.CPP to COMMON + C,
        Lang.SQL to listOf(Rule(SymbolKind.TABLE, "(?i)^\\s*create\\s+(?:or\\s+replace\\s+)?(?:temp\\w*\\s+)?(?:table|view)\\s+(?:if\\s+not\\s+exists\\s+)?[\"`]?([\\w.]+)"), Rule(SymbolKind.FUNCTION, "(?i)^\\s*create\\s+(?:or\\s+replace\\s+)?(?:function|procedure|trigger)\\s+(?:if\\s+not\\s+exists\\s+)?[\"`]?([\\w.]+)")),
        Lang.BASH to listOf(Rule(SymbolKind.FUNCTION, "^\\s*(?:function\\s+)?([\\w-]+)\\s*\\(\\)")),
        Lang.CSS to listOf(Rule(SymbolKind.SELECTOR, "^\\s*([.#@]?[A-Za-z][^{};]{0,80}?)\\s*\\{")),
        Lang.MARKDOWN to listOf(Rule(SymbolKind.HEADING, "^#{1,4}\\s+(.{1,80})")),
        Lang.HTML to listOf(Rule(SymbolKind.ELEMENT, "\\sid=[\"']([\\w-]+)[\"']"), Rule(SymbolKind.FUNCTION, "^\\s*(?:async\\s+)?function\\s+(\\w+)")),
        Lang.XML to listOf(Rule(SymbolKind.ELEMENT, "android:(?:id|name)=\"(?:@\\+id/)?([\\w.]+)\"")),
    )
    private val JS get() = listOf(Rule(SymbolKind.CLASS, "^\\s*(?:export\\s+)?(?:default\\s+)?(?:abstract\\s+)?class\\s+(\\w+)"), Rule(SymbolKind.FUNCTION, "^\\s*(?:export\\s+)?(?:default\\s+)?(?:async\\s+)?function\\s*\\*?\\s*(\\w+)"),
        Rule(SymbolKind.FUNCTION, "^\\s*(?:export\\s+)?(?:const|let|var)\\s+(\\w+)\\s*(?::[^=]+)?=\\s*(?:async\\s*)?(?:function|\\([^)]*\\)\\s*(?::[^=]+)?=>|\\w+\\s*=>)"), Rule(SymbolKind.METHOD, "^\\s+(?:public |private |protected |static |async |readonly |get |set )*(?!if|for|while|switch|catch|return|function)(\\w+)\\s*\\([^)]*\\)\\s*(?::[^{]+)?\\{"),
        Rule(SymbolKind.CONSTANT, "^(?:export\\s+)?const\\s+(\\w+)"))
    private val C get() = listOf(Rule(SymbolKind.CLASS, "^\\s*(?:typedef\\s+)?(?:struct|union|enum)\\s+(\\w+)\\s*\\{"), Rule(SymbolKind.FUNCTION, "^(?!return|else|if|for|while|switch|#|typedef)[\\w:*&<>,\\s]+?[\\s*&](?:\\w+::)?(~?\\w+)\\s*\\([^;]*(?:\\{|$)"))

    private val IMPORTS: Map<Lang, Regex> = mapOf(
        Lang.KOTLIN to Regex("^import\\s+([\\w.]+)"), Lang.JAVA to Regex("^import\\s+(?:static\\s+)?([\\w.]+)"), Lang.PYTHON to Regex("^\\s*(?:from\\s+([\\w.]+)\\s+import|import\\s+([\\w.]+))"),
        Lang.JAVASCRIPT to JS_IMPORT, Lang.TYPESCRIPT to JS_IMPORT, Lang.DART to Regex("^\\s*(?:import|export|part)\\s+['\"]([^'\"]+)"), Lang.GO to Regex("^\\s*(?:import\\s+)?(?:\\w+\\s+)?\"([\\w./-]+)\"\\s*$"), Lang.RUST to Regex("^\\s*(?:pub\\s+)?(?:use|mod)\\s+([\\w:]+)"),
        Lang.C to Regex("^\\s*#include\\s+[<\"]([^>\"]+)"), Lang.CPP to Regex("^\\s*#include\\s+[<\"]([^>\"]+)"), Lang.HTML to Regex("(?:src|href)=[\"']([^\"'#?]+\\.(?:js|css|html|mjs))"), Lang.CSS to Regex("@import\\s+(?:url\\()?[\"']([^\"']+)"), Lang.BASH to Regex("^\\s*(?:source|\\.)\\s+([\\w./-]+)"),
    )
    private val JS_IMPORT get() = Regex("(?:from\\s+|import\\s+|require\\(\\s*|import\\(\\s*)['\"]([^'\"]+)['\"]")
    private val ENTRY = Regex("^\\s*(?:suspend\\s+)?fun main\\s*\\(|if __name__ == ['\"]__main__['\"]|public static void main|^func main\\(|^\\s*fn main\\(|^\\s*(?:int|void) main\\s*\\(|void main\\(|createRoot\\(|app\\.listen\\(|class \\w+ *: *(?:Component|AppCompat)?Activity\\(|: Application\\(")
    private val TEST = Regex("(?i)(^|/)(tests?|androidTest|__tests__|spec)/|(^|/)test_[^/]+$|(_test|\\.test|\\.spec|Test|Tests|Spec)\\.[a-z]+$")

    fun of(path: String, text: String): Outline {
        val lang = Lang.of(path); val raw = text.split('\n'); val lines = if (text.length > 1_500_000) emptyList() else raw
        val lexed = Lexer(lang).all(lines.joinToString("\n")).takeIf { lines.isNotEmpty() }.orEmpty()
        // Sin comentarios ni cadenas, para que «class» dentro de un texto no cuente.
        val code = lines.mapIndexed { i, l -> blank(l, lexed.getOrNull(i)?.tokens.orEmpty(), lang) }
        val rules = RULES[lang].orEmpty(); val found = ArrayList<Symbol>(); val imports = LinkedHashSet<String>()
        lines.forEachIndexed { i, line ->
            if (line.length > 2_000) return@forEachIndexed
            IMPORTS[lang]?.let { r -> r.findAll(line).forEach { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { imports += it } } }
            val source = if (lang in RAW) line else code[i]
            if (source.isBlank() || found.size > 3_000) return@forEachIndexed
            if (lang == Lang.HTML) { rules.forEach { r -> r.regex.findAll(source).forEach { found += Symbol(it.groupValues[1], r.kind, i + 1, i + 1, line.trim().take(120)) } }; return@forEachIndexed }
            for (r in rules) { val m = r.regex.find(source) ?: continue; val name = m.groupValues[r.group].trim(); if (name.isEmpty() || name in lang.keywordSet) continue
                found += Symbol(name, r.kind, i + 1, end(lang, lines, code, lexed, i), line.trim().removeSuffix("{").trim().take(160)); break }
        }
        // Una función dentro de una clase es un método; se guarda a quién pertenece.
        val nested = found.map { s ->
            val p = found.lastOrNull { it !== s && it.kind in OWNERS && it.line < s.line && it.end >= s.end && it.end > it.line }
            if (p == null) s else s.copy(kind = if (s.kind == SymbolKind.FUNCTION) SymbolKind.METHOD else s.kind, parent = p.name)
        }.filterNot { it.kind == SymbolKind.CONSTANT && found.any { f -> f.kind in setOf(SymbolKind.FUNCTION, SymbolKind.METHOD) && f.line < it.line && f.end >= it.line } }
        return Outline(nested, imports.toList(), Words.of(path + "\n" + text), raw.size, lines.any { it.length < 400 && ENTRY.containsMatchIn(it) }, TEST.containsMatchIn(path))
    }

    private val RAW = setOf(Lang.HTML, Lang.XML, Lang.MARKDOWN, Lang.SQL)
    private val OWNERS = setOf(SymbolKind.CLASS, SymbolKind.INTERFACE, SymbolKind.OBJECT, SymbolKind.ENUM)

    private fun blank(line: String, tokens: List<Token>, lang: Lang): String {
        if (tokens.none { it.kind == Tok.COMMENT || it.kind == Tok.STRING }) return line
        val b = StringBuilder(line); tokens.filter { it.kind == Tok.COMMENT || it.kind == Tok.STRING }.forEach { t -> for (i in t.start until minOf(t.end, b.length)) if (b[i] != '\t') b.setCharAt(i, if (t.kind == Tok.STRING && (i == t.start || i == t.end - 1)) '"' else ' ') }
        return b.toString()
    }

    private fun end(lang: Lang, lines: List<String>, code: List<String>, lexed: List<Lexer.Line>, at: Int): Int {
        if (lang == Lang.MARKDOWN) { val level = lines[at].takeWhile { it == '#' }.length; for (i in at + 1 until lines.size) if (lexed[i].tokens.firstOrNull()?.kind == Tok.HEADING && lines[i].takeWhile { it == '#' }.length <= level) return i; return lines.size }
        if (lang == Lang.PYTHON) {
            val own = lines[at].takeWhile(Char::isWhitespace).length; var last = at; var opened = false
            for (i in at until lines.size) { if (i > at && opened && code[i].isNotBlank()) { if (lines[i].takeWhile(Char::isWhitespace).length <= own && lexed[i].tokens.firstOrNull()?.let { it.kind != Tok.STRING } != false) break; last = i } else if (i > at && code[i].isNotBlank()) last = i; if (code[i].trimEnd().endsWith(":")) opened = true; if (!opened && i - at > 30) break }
            return last + 1
        }
        if (lang == Lang.SQL) { for (i in at until lines.size) if (';' in code[i]) return i + 1; return lines.size }
        var depth = 0; var seen = false; var round = 0
        for (i in at until minOf(lines.size, at + 6_000)) {
            for (t in lexed[i].tokens) if (t.kind == Tok.BRACKET) when (lines[i][t.start]) { '{' -> { depth++; seen = true }; '}' -> depth--; '(' -> round++; ')' -> round-- }
            if (seen && depth <= 0) return i + 1
            // Sin cuerpo entre llaves: «fun x() = …» o una declaración suelta.
            if (!seen && round <= 0 && i >= at && !Regex("(=|->|=>|,|\\|\\||&&|\\+|\\?:|:)\\s*$").containsMatchIn(code[i]) && !Regex("^\\s*(\\.|\\?:|\\{|:|throws|where|=)").containsMatchIn(code.getOrNull(i + 1).orEmpty())) return i + 1
        }
        return at + 1
    }
}

/** Palabras de un código o de una pregunta: parte «getUserName» y «user_name» en trozos, para que «usuario user» encuentre los dos. */
object Words {
    private val WORD = Regex("[\\p{L}_$][\\p{L}\\d_$]*"); private val PART = Regex("\\p{Lu}+(?=\\p{Lu}\\p{Ll})|\\p{Lu}?\\p{Ll}+|\\p{Lu}+|\\d+")
    private val STOP = setOf("the", "and", "for", "val", "var", "fun", "def", "int", "return", "this", "self", "new", "null", "true", "false", "import", "from", "string", "public", "private", "const", "let", "class", "void", "package", "com", "org", "www", "http", "https", "que", "los", "las", "una", "uno", "con", "por", "para", "del", "como", "este", "esta", "mi", "me", "el", "la", "de", "en", "un", "se", "al", "lo", "es", "no", "si", "su", "tu", "y", "o", "a", "e",
        "agrega", "agregar", "crea", "crear", "haz", "hacer", "cambia", "cambiar", "quiero", "necesito", "corrige", "corregir", "mejora", "mejorar", "funcion", "archivo", "archivos", "codigo", "proyecto", "app", "aplicacion", "programa", "error", "add", "fix", "make", "file", "code")

    fun of(text: String, max: Int = 1_200): Set<String> {
        val out = LinkedHashSet<String>()
        for (m in WORD.findAll(text)) { if (out.size >= max) break; val w = m.value; if (w.length > 60) continue; val low = w.plain(); if (low.length > 2 && low !in STOP) out += low; val p = PART.findAll(w).map { it.value.plain() }.toList(); if (p.size > 1) p.forEach { if (it.length > 2 && it !in STOP) out += it } }
        return out
    }

    /** Las palabras de una petición, con sus equivalentes en inglés: el código suele estar en inglés y la petición, en español. */
    fun query(text: String): List<String> = concepts(text).flatten().distinct()

    /** Cada palabra de la petición con sus equivalentes: juntos cuentan como una sola idea. */
    fun concepts(text: String): List<List<String>> = of(text, 60).map { w -> (listOf(w) + SPANISH[w].orEmpty() + (if (w.endsWith("es") && w.length > 5) listOf(w.dropLast(2)) else if (w.endsWith("s") && w.length > 4) listOf(w.dropLast(1)) else emptyList()).flatMap { listOf(it) + SPANISH[it].orEmpty() }).distinct() }

    private val SPANISH: Map<String, List<String>> = mapOf("consumo" to "usage power battery cost", "periodica" to "periodic schedule worker interval", "periodico" to "periodic schedule worker interval", "segundo" to "background", "plano" to "background", "rapido" to "fast", "lento" to "slow", "gasto" to "cost usage", "grabar" to "record save", "leer" to "read", "escribir" to "write", "copia" to "backup copy", "clave" to "key secret", "idioma" to "language translate", "traduccion" to "translate translation", "filtro" to "filter", "orden" to "command sort order", "ordenar" to "sort", "compilar" to "build compile", "compilacion" to "build", "rama" to "branch", "buscar" to "search find query", "busqueda" to "search find query", "usuario" to "user", "usuarios" to "user users", "boton" to "button", "pantalla" to "screen view", "guardar" to "save store", "borrar" to "delete remove", "eliminar" to "delete remove", "cliente" to "client customer", "clientes" to "client customer", "venta" to "sale order", "ventas" to "sales sale order", "precio" to "price", "contrasena" to "password", "sesion" to "session login auth", "iniciar" to "start login init", "lista" to "list", "ajustes" to "settings", "configuracion" to "settings config", "bateria" to "battery power", "red" to "network http", "conexion" to "connection network", "notificacion" to "notification", "avisos" to "notification alert", "imagen" to "image", "camara" to "camera", "voz" to "voice speech", "mensaje" to "message", "chat" to "chat message", "historial" to "history", "prueba" to "test", "pruebas" to "test tests", "base" to "database db", "datos" to "data", "tabla" to "table", "fecha" to "date", "hora" to "time", "sumar" to "sum add", "suma" to "sum add", "total" to "total sum", "calcular" to "calc compute", "calculo" to "calc compute", "carrito" to "cart", "producto" to "product item", "productos" to "product item", "inventario" to "inventory stock", "exportar" to "export", "importar" to "import", "color" to "color theme", "tema" to "theme", "tarea" to "task todo", "tareas" to "task tasks todo", "juego" to "game", "puntos" to "score points", "puntaje" to "score", "jugador" to "player", "enemigo" to "enemy", "mapa" to "map", "ruta" to "route path", "permiso" to "permission", "permisos" to "permission", "cuenta" to "account count", "pago" to "payment", "correo" to "email mail", "enviar" to "send", "recibir" to "receive", "abrir" to "open", "cerrar" to "close", "agente" to "agent", "memoria" to "memory", "radar" to "radar", "texto" to "text", "numero" to "number", "archivo" to "file", "carpeta" to "folder directory", "descargar" to "download", "subir" to "upload", "actualizar" to "update refresh", "servidor" to "server", "visual" to "visual vision").mapValues { it.value.split(' ') }

    private fun String.plain() = java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim('_', '$')
    private val MARKS = Regex("\\p{Mn}+")
}
