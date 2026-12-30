package com.nexus.os.core.code

/** Dónde se puede ejecutar de verdad cada lenguaje. */
enum class RunWhere(val label: String) {
    PREVIEW("Vista previa, en el teléfono"), SANDBOX("En el teléfono, aislado y sin internet"), TERMUX("En Termux, si está instalado"), CLOUD("En GitHub Actions"), NONE("No se ejecuta")
}
/** Hasta dónde llega el análisis local, sin IA. */
enum class CheckLevel(val label: String) { STRICT("Sintaxis completa"), BASIC("Llaves, comillas y errores comunes"), NONE("Sin análisis") }

enum class Lang(
    val label: String, val exts: Set<String>, val run: Set<RunWhere>, val check: CheckLevel, val symbols: Boolean,
    internal val line: List<String> = listOf("//"), internal val block: Pair<String, String>? = "/*" to "*/", internal val nested: Boolean = false,
    internal val triple: List<String> = emptyList(), internal val quotes: String = "\"'", internal val template: Boolean = false, val indent: Int = 4, internal val braces: Boolean = true,
    keywords: String = "", types: String = "",
) {
    PYTHON("Python", setOf("py", "pyw", "pyi"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, listOf("#"), null, triple = listOf("\"\"\"", "'''"), braces = false,
        keywords = "False None True and as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield match case", types = "int str float bool list dict set tuple bytes object self cls print len range open"),
    JAVASCRIPT("JavaScript", setOf("js", "mjs", "cjs", "jsx"), setOf(RunWhere.SANDBOX, RunWhere.PREVIEW, RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, template = true, indent = 2,
        keywords = JS, types = "Array Boolean Date Error JSON Map Math Number Object Promise RegExp Set String Symbol console document window"),
    TYPESCRIPT("TypeScript", setOf("ts", "tsx", "mts"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, template = true, indent = 2,
        keywords = "$JS interface type enum implements private public protected readonly abstract declare namespace as is keyof infer satisfies", types = "any unknown never string number boolean void object Array Record Partial Promise Map Set console"),
    HTML("HTML", setOf("html", "htm", "vue", "svelte"), setOf(RunWhere.PREVIEW), CheckLevel.BASIC, true, emptyList(), "<!--" to "-->", indent = 2, braces = false),
    CSS("CSS", setOf("css", "scss", "less"), setOf(RunWhere.PREVIEW), CheckLevel.BASIC, true, emptyList(), indent = 2),
    KOTLIN("Kotlin", setOf("kt", "kts"), setOf(RunWhere.CLOUD), CheckLevel.BASIC, true, nested = true, triple = listOf("\"\"\""),
        keywords = "abstract actual annotation as break by catch class companion const constructor continue crossinline data do else enum expect external false final finally for fun get if import in infix init inline inner interface internal is lateinit noinline null object open operator out override package private protected public reified return sealed set super suspend tailrec this throw true try typealias val value var vararg when where while", types = "Any Boolean Byte Char Double Float Int List Long Map Nothing Set Short String Unit Array Flow"),
    JAVA("Java", setOf("java"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, triple = listOf("\"\"\""),
        keywords = "abstract assert break case catch class const continue default do else enum extends false final finally for goto if implements import instanceof interface native new null package private protected public record return sealed static strictfp super switch synchronized this throw throws transient true try var void volatile while yield", types = "boolean byte char double float int long short String Object List Map Set Integer Long Double Boolean"),
    DART("Dart", setOf("dart"), setOf(RunWhere.CLOUD), CheckLevel.BASIC, true, triple = listOf("\"\"\"", "'''"), indent = 2,
        keywords = "abstract as assert async await base break case catch class const continue covariant default deferred do dynamic else enum export extends extension external factory false final finally for get hide if implements import in interface is late library mixin new null on operator part required rethrow return sealed set show static super switch sync this throw true try typedef var void when while with yield", types = "int double String bool List Map Set Future Stream Widget BuildContext num Object"),
    GO("Go", setOf("go"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, template = true,
        keywords = "break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var true false nil iota", types = "bool byte complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string uint uint8 uint16 uint32 uint64 uintptr any"),
    RUST("Rust", setOf("rs"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, nested = true, quotes = "\"",
        keywords = "as async await break const continue crate dyn else enum extern false fn for if impl in let loop match mod move mut pub ref return self Self static struct super trait true type unsafe use where while", types = "bool char f32 f64 i8 i16 i32 i64 i128 isize str u8 u16 u32 u64 u128 usize String Vec Option Result Box"),
    C("C", setOf("c", "h"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, keywords = CK, types = CT),
    CPP("C++", setOf("cpp", "cc", "cxx", "hpp", "hh"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true,
        keywords = "$CK alignas alignof and bool catch class concept consteval constexpr const_cast decltype delete dynamic_cast explicit export false final friend mutable namespace new noexcept nullptr operator or override private protected public reinterpret_cast requires static_assert static_cast template this throw true try typeid typename using virtual", types = "$CT string vector map set unique_ptr shared_ptr"),
    SQL("SQL", setOf("sql"), setOf(RunWhere.NONE), CheckLevel.BASIC, true, listOf("--"), quotes = "'\"", indent = 2,
        keywords = "add all alter and as asc begin between by case check column commit constraint create cross database default delete desc distinct drop else end exists foreign from full group having if in index inner insert into is join key left like limit not null on or order outer primary references returning right rollback select set table then transaction trigger union unique update using values view when where with", types = "bigint blob boolean char date decimal double float int integer json jsonb numeric real serial smallint text time timestamp uuid varchar"),
    JSON("JSON", setOf("json", "jsonc", "webmanifest", "geojson"), setOf(RunWhere.PREVIEW), CheckLevel.STRICT, false, emptyList(), null, quotes = "\"", indent = 2, keywords = "true false null"),
    XML("XML", setOf("xml", "svg", "xsd", "plist"), setOf(RunWhere.PREVIEW), CheckLevel.STRICT, true, emptyList(), "<!--" to "-->", braces = false),
    YAML("YAML", setOf("yml", "yaml"), setOf(RunWhere.NONE), CheckLevel.BASIC, false, listOf("#"), null, indent = 2, braces = false, keywords = "true false null yes no on off"),
    MARKDOWN("Markdown", setOf("md", "markdown"), setOf(RunWhere.PREVIEW), CheckLevel.NONE, true, emptyList(), null, quotes = "", indent = 2, braces = false),
    BASH("Bash", setOf("sh", "bash", "zsh"), setOf(RunWhere.TERMUX, RunWhere.CLOUD), CheckLevel.BASIC, true, listOf("#"), null, indent = 2, braces = false,
        keywords = "if then else elif fi for while until do done case esac function in select return exit break continue local export readonly declare set unset shift trap source eval exec", types = "echo cd ls cat grep sed awk printf test read mkdir rm cp mv curl"),
    TEXT("Texto", setOf("txt", "gradle", "properties", "toml", "ini", "cfg", "conf", "gitignore", "csv", "log", "pro", "env"), setOf(RunWhere.NONE), CheckLevel.NONE, false, listOf("#"), null, quotes = "\"", braces = false);

    /** Los bloques se marcan con llaves. */
    val hasBraces get() = braces
    /** Palabras propias del lenguaje, para el autocompletado. */
    val words get() = keywordSet + typeSet
    internal val keywordSet = keywords.split(' ').filter(String::isNotEmpty).toSet()
    internal val typeSet = types.split(' ').filter(String::isNotEmpty).toSet()

    companion object {
        private val BY_EXT = entries.flatMap { l -> l.exts.map { it to l } }.toMap()
        fun of(path: String): Lang {
            val n = Paths.name(path).lowercase()
            return when { n == "dockerfile" || n == "makefile" -> BASH; n.endsWith(".gradle") -> KOTLIN; else -> BY_EXT[Paths.ext(path)] ?: TEXT }
        }
    }
}

private const val JS = "async await break case catch class const continue debugger default delete do else export extends false finally for from function get if import in instanceof let new null of return set static super switch this throw true try typeof undefined var void while with yield"
private const val CK = "auto break case const continue default do else enum extern for goto if inline register restrict return signed sizeof static struct switch typedef union unsigned volatile while"
private const val CT = "bool char double float int long short void size_t int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t FILE NULL"
