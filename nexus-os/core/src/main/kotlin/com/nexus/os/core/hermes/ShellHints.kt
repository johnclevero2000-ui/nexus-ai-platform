package com.nexus.os.core.hermes

/** Explica los errores corrientes de la terminal sin preguntar a la IA. */
object ShellHints {
    private val ALL: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        Regex("(?:line \\d+: |bash: )([\\w.+-]+): command not found") to { m -> "«${m.groupValues[1]}» no está instalado, o está mal escrito. Si es un programa de Debian: apt-get install -y ${m.groupValues[1]}" },
        Regex("No module named '([\\w]+)") to { m -> "A Python le falta «${m.groupValues[1]}». Prueba: apt-get install -y python3-${m.groupValues[1].lowercase()}" },
        Regex("Cannot find module '([^'./][^']*)'") to { m -> "A Node le falta «${m.groupValues[1]}». En la carpeta del proyecto: npm install ${m.groupValues[1]}" },
        Regex("externally-managed-environment") to { _ -> "Debian no deja instalar con pip aquí. Usa apt-get install -y python3-…, o un entorno: apt-get install -y python3-venv; python3 -m venv .venv" },
        Regex("No space left on device") to { _ -> "El teléfono se quedó sin espacio. Libera algo y repite" },
        Regex("(?:Could not resolve|Temporary failure in name resolution|Network is unreachable)") to { _ -> "No hay conexión a internet, o la dirección está mal" },
        Regex("Unable to locate package (\\S+)") to { m -> "Debian no conoce «${m.groupValues[1]}». Actualiza la lista con apt-get update y revisa el nombre" },
        Regex("Permission denied") to { _ -> "Falta permiso sobre ese archivo. Si es un programa tuyo: chmod +x archivo, o ejecútalo con bash o python3 delante" },
        Regex("(?:SyntaxError|syntax error)") to { _ -> "Hay algo mal escrito en el código: mira la línea que señala el error" },
        Regex("(?:cannot access|cannot open|can't open file|cd|No such file)[^\\n]*(?:No such file or directory|directory)") to { _ -> "Ese archivo o carpeta no existe aquí. Mira con ls lo que hay" },
        Regex("Address already in use") to { _ -> "Ese puerto ya lo usa otro programa. Míralo en Procesos" },
    )
    fun of(output: String, exit: Int?): String { val end = output.takeLast(4_000); ALL.firstNotNullOfOrNull { (r, f) -> r.findAll(end).lastOrNull()?.let(f) }?.let { return it }
        return when (exit) { 137 -> "Android cerró el programa, casi siempre por falta de memoria"; 124 -> "Tardó demasiado"; 130, 143 -> "Se detuvo antes de terminar"; else -> "" } }
}
