# Arquitectura de NEXUS CODE

Dos capas, como el resto de NEXUS OS:

- `core/…/core/code/`: Kotlin puro, sin Android. Se prueba en segundos en cualquier computadora.
- `app/…/code/` y `app/…/ui/Code*.kt`: lo que necesita Android.

## Núcleo

| Archivo | Qué hace |
|---|---|
| `Paths.kt` | Rutas seguras, exclusiones, ocultador de claves |
| `Workspace.kt` | Archivos del proyecto, ZIP seguro, TAR |
| `Lang.kt`, `Lexer.kt`, `Symbols.kt`, `Check.kt` | 18 lenguajes: colores, símbolos y comprobaciones locales |
| `Diff.kt` | Diferencias, aprobación por partes y parches por texto exacto y único |
| `Index.kt` | Índice incremental, relaciones entre archivos y motor de contexto |
| `Tools.kt` | Lista cerrada de herramientas, protocolo JSON, modos y permisos |
| `Agent.kt`, `TaskCodec.kt` | Ciclo del agente, límites, estados y su guardado |
| `GitHub.kt`, `UrlWeb.kt` | GitHub por su API oficial, sin Git instalado |
| `BuildLog.kt`, `Templates.kt`, `Voice.kt` | Registros de compilación, plantillas y flujos, órdenes y perfiles de modelo |

## Aplicación

| Archivo | Qué hace |
|---|---|
| `Projects.kt` | Crear, importar, exportar, puntos de restauración, estado frente a GitHub, borradores |
| `SqlIndex.kt` | Índice en SQLite, uno por proyecto, con búsqueda de texto |
| `CodeEngine.kt` | Une agente, IA, GitHub, Termux, pruebas y compilaciones |
| `CodeTermux.kt` | Copia el proyecto a Termux y ejecuta una orden revisada |
| `Preview.kt` | Vista previa aislada y JavaScript sin Node |
| `CodeService.kt` | Mantiene viva la tarea con un aviso que permite cancelarla |
| `CodeTools.kt` | Órdenes por voz y texto; búsqueda de documentación |
| `SoraLanguage.kt` | Colores, autocompletado y errores en el editor |

## Datos

La base de datos pasa de la versión 6 a la 7 con una migración automática que solo añade tablas: `code_projects`, `code_tasks`, `code_notes`, `code_points`, `code_runs`. Los archivos de cada proyecto están en la carpeta privada `files/code/<número>/`.

## Cómo trabaja el agente

1. Busca en el índice lo relacionado con la petición y arma un contexto pequeño: fragmentos y un mapa de rutas y símbolos.
2. Calcula el coste máximo de la consulta. Si puede pasar el límite, no la envía.
3. El modelo contesta con un JSON: nota, plan y acciones.
4. Cada acción se valida, pasa por los permisos y, si hace falta, te pregunta con las diferencias a la vista.
5. Antes de escribir se guarda un punto de restauración. Si el archivo cambió desde que el agente lo leyó, no se pisa.
6. Lo escrito se comprueba en el teléfono. Los errores vuelven al modelo, con un máximo de intentos.
7. El informe final separa lo comprobado de lo que solo afirma el modelo. Si no se probó nada, lo dice.

El catálogo de OpenUncensored no informa qué modelos admiten llamadas a herramientas ni JSON. Por eso CODE usa su propio formato de texto, igual para todos.

## Editor

[Sora Editor](https://github.com/Rosemoe/sora-editor) 0.23.6, de Rosemoe, licencia LGPL 2.1, usado como biblioteca sin modificar. Sus clases no se ofuscan, para que se pueda sustituir. Se eligió esa versión porque es la compatible con el Kotlin del proyecto. No trae plegado de código ni varios cursores; el minimapa y el esquema del archivo son de NEXUS.

## Flujos de GitHub

- `nexus-os.yml`: la versión oficial, con firma y publicación.
- `nexus-prueba.yml`: propuestas de «Self Development», en ramas `nexus-mejora/**`, sin secretos.
