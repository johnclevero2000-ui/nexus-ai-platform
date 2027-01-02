# NEXUS AGENT CORE

Une NEXUS OS con el motor original **Hermes Agent**, de Nous Research. Hermes planifica, usa herramientas, recuerda y aprende. NEXUS lo instala, le presta los modelos y el teléfono, decide qué puede hacer y controla el gasto.

Está en *Más → Agent Core*. Es opcional: sin él, el resto de NEXUS funciona igual.

## Versión usada

| | |
|---|---|
| Proyecto | <https://github.com/NousResearch/hermes-agent> |
| Versión | 1.1.3 |
| Commit | `2973acab88a1580343b65a9811748f0c3e14840f` |
| Licencia | MIT |
| Cambios en su código | **Ninguno** |

NEXUS comprueba que el código descargado sea exactamente ese commit. Lo que añade va por vías que Hermes ofrece: un complemento (`nexus-guard`), su servidor de API, un servidor MCP y su archivo de configuración. No se descargan las carpetas `apps`, `tests`, `tests-js`, `contributors`, `website`, `plugin-catalog`, `optional-skills`, `evals` ni `assets`, que no hacen falta.

### Por qué no el paquete de Termux

La documentación de Hermes advierte que su paquete oficial para Termux está roto por ahora. Al probarlo en un servidor ARM64 se instaló y arrancó, pero es una versión de desarrollo (0.23.6, 4 de diciembre de 2026). Se eligió la versión estable, dentro de un Debian que Termux ejecuta con `proot-distro`, sin root. Para pasar al paquete oficial cuando madure basta cambiar `motor.sh`: la comunicación es la misma.

## Arquitectura

```
NEXUS OS (Android)                         Termux, sin root
┌─────────────────────────────┐            ┌─────────────────────────────┐
│ Pantalla Agent Core         │            │ Debian 13 (proot)           │
│ CoreEngine: tareas, permisos│── tareas ─▶│ Hermes Agent, API :8742     │
│                             │◀─ sucesos ─│                             │
│ LocalServer (127.0.0.1)     │            │                             │
│  /v1/chat/completions       │◀─ modelos ─│ cada consulta a la IA       │
│  /gate                      │◀─ ¿puedo? ─│ nexus-guard, antes de cada  │
│  /mcp                       │◀─ teléfono │ herramienta                 │
└──────────┬──────────────────┘            └─────────────────────────────┘
           ▼ clave, modelo, tope y presupuesto
   OpenUncensored u otro proveedor
```

- Todo va por `127.0.0.1`, con dos claves locales al azar guardadas cifradas. NEXUS rechaza peticiones con otro `Host` o que vengan de una página web.
- **La clave de la IA no sale de NEXUS.** Hermes pide «principal» o «auxiliar»; NEXUS elige el modelo, limita la respuesta y comprueba el presupuesto antes de cada consulta.
- **Los permisos se deciden en NEXUS**, no en la pantalla ni en el motor. Si NEXUS no responde, no se hace nada.

| Código | Qué hace |
|---|---|
| `core/hermes/HermesClient` | Tareas, sucesos en vivo, reconexión, permisos, parar, conversaciones, horario |
| `core/hermes/Gate` | Decide si se permite, se pregunta o se niega |
| `core/hermes/LlmRelay`, `Diet` | Consultas a la IA y ahorro de tokens |
| `core/hermes/McpServer` | Presta las funciones del teléfono y tus herramientas |
| `core/hermes/CoreAgent`, `OwnTool`, `SkillFile` | Especialistas, herramientas propias y habilidades |
| `core/hermes/HermesSetup`, `resources/nexus-hermes` | Configuración, guardián y `motor.sh` |
| `app/hermes/CoreEngine`, `CoreBox`, `CoreShell`, `CoreAlarm` | Ciclo de vida, Termux, terminal y despertador |

## Instalar

1. Instala **Termux desde F-Droid** (el de Google Play no sirve) y ábrelo una vez.
2. En NEXUS: *Más → Agent Core*. Da el permiso «Usar Termux».
3. Si Termux no acepta órdenes, NEXUS te da una línea para pegar en él.
4. Pulsa **Instalar**. Hacen falta 2,5 GB libres. Usa WiFi y deja el teléfono cargando.
5. Si Android pregunta si Termux puede trabajar en segundo plano, permítelo.

Si la instalación se corta, «Reintentar» sigue donde iba.

## Qué puedes hacer

- **Tarea:** pide, mira cada paso, añade indicaciones a mitad y detén con PARAR. Desde el chat o por voz: «pídele al motor que…».
- **Agentes:** 11 especialistas (Code, Debugger, Architect, Security, Research, Radar, Analyst, Studio, Game, Bots y Mobile) y los que crees, con instrucciones, herramientas, modelo y límites propios. NEXUS elige por las palabras de la tarea, sin gastar. Un agente solo puede restar permisos.
- **Terminal:** Debian con salida en vivo, carpeta recordada, historial, procesos, corte y explicación de los errores corrientes sin IA.
- **Archivos:** lo que crea el agente: ver, editar, guardar en el teléfono o pasar a Code (editor, vista previa, GitHub Actions y APK).
- **Memoria:** la de Hermes: ver, editar, borrar, importar, exportar o apagar.
- **Habilidades:** formato Agent Skills: crear, importar, editar, validar, apagar, exportar y borrar. El modelo no se reentrena: lee esas notas.
- **Herramientas:** describe una; el agente la escribe en Python y la prueba; tú la revisas, la pruebas y la enciendes. Si sale a internet, escribe o borra archivos, o lanza programas, pregunta en cada uso.
- **Horario:** tareas repetidas. Si el motor está apagado, NEXUS lo enciende a la hora y lo vuelve a apagar.
- **Ajustes:** autonomía, permisos por herramienta, gasto, proveedor y modelo, y registro del motor.

### Autonomía

| Modo | Comportamiento |
|---|---|
| Asistido | Pregunta antes de escribir, ejecutar o usar el teléfono |
| Autónomo | Hace solo lo rutinario en su carpeta |
| Experto | Tú decides herramienta por herramienta |

En los tres, borrar, instalar, publicar o enviar datos pide permiso cada vez. El agente nunca puede leer ni cambiar sus propias reglas, ni tocar archivos de claves.

## Consumo y rendimiento

Medido, no estimado, salvo donde se dice.

| Medida | Resultado |
|---|---|
| Instalación, ARM64 (Termux en servidor) | 1 min 45 s |
| Instalación, Android 14 emulado | 3 a 5 min |
| Arranque | 10 s en ARM64, 13 a 17 s emulado |
| Memoria en reposo | 280 MB en ARM64 (y un segundo proceso de 140 MB al arrancar); hasta 610 MB emulado, con una tarea hecha |
| Espacio | Cerca de 1 GB |
| Parar una tarea | Menos de 0,1 s |
| Tokens de entrada por consulta | De unos 7250 a unos 4100 con «Ahorrar tokens» |

Una tarea corta son 2 a 4 consultas; una de programar, 5 a 15. Con 40 tareas cortas al día son unos 0,5 millones de tokens de entrada (estimación). El coste depende del precio de tu modelo, que NEXUS enseña en *Ajustes*. El límite de fábrica es US$0.10 al día y US$1 al mes para el motor, dentro de tu límite general. Al llegar, se detiene.

Cómo se ahorra: instrucciones resumidas, herramientas que no se van a usar fuera, modelo económico, tareas internas al auxiliar, resumen automático de conversaciones largas, tope de pasos y de tokens por tarea, y nada de razonamiento oculto. El motor se apaga a los 15 minutos sin uso.

## Seguridad y sus límites

- `proot` **no es una caja fuerte**: el Debian es un espacio aparte, no un muro. Un programa decidido podría salir a los archivos de Termux. Por eso el motor no tiene tu clave de IA ni acceso a tus archivos, y lo delicado se pregunta.
- Reconocer órdenes peligrosas ayuda contra accidentes, no contra alguien que se empeñe en ocultarlas.
- Lo que llega de páginas, pantallas y archivos se marca como datos, pero ningún filtro detecta todas las trampas. Lee lo que apruebas.
- Bancos, contraseñas y códigos siguen bloqueados en el control del teléfono.

## Dependencias y licencias

| Pieza | Licencia | Dónde |
|---|---|---|
| Hermes Agent 1.1.3 | MIT | Debian, con las huellas de su `uv.lock` |
| Python 3.14, uv, ripgrep | PSF, Apache-2.0/MIT, MIT/Unlicense | Los instala Hermes |
| 88 paquetes de Python | Casi todos MIT, BSD o Apache-2.0; `certifi`, `pathspec` y `tqdm`, MPL-2.0 | Los instala Hermes |
| Debian 13 | Varias, libres | Imagen `debian:13-slim` |
| Termux y proot-distro | GPL-3.0 | Repositorio de Termux |

La aplicación no lleva dentro código de Hermes: se descarga al instalar. No se añadió ninguna biblioteca a la APK.

## Actualizar, recuperar y quitar

- **Actualizar:** la versión está fijada en `HermesSetup`. Al subirla en una versión nueva de NEXUS, la pantalla ofrece instalarla; memoria, habilidades y archivos se conservan.
- **Si no arranca:** *Ajustes → Registro del motor*, y *Ajustes de NEXUS → Diagnóstico → Motor Agent Core*.
- **Si Android cierra NEXUS a mitad:** al volver se recupera la tarea. Si el motor también se cerró, se avisa y no se repite sola.
- **Quitar:** borra Hermes y su Debian. Tu memoria, habilidades y archivos se quedan en `~/.nexus-core` de Termux.

## Pruebas

Versión 0.9.158, el 2 de enero de 2027:

| Prueba | Resultado |
|---|---|
| Código, con el Hermes auténtico en una parte | 219 de 219 |
| Android 14, 15, 16 y 17 emulados | 153 pruebas en cada uno, sin fallos. En Android 17 dos no se hicieron porque GitHub agotó su cuota |
| Siete de ellas, con Hermes de verdad | Instalar, encender, crear y ejecutar un programa, pedir y negar permisos, usar el teléfono, límite de gasto, parar, memoria, habilidades, horario, especialistas, terminal, herramientas propias, despertar apagado y recuperar conversaciones |
| `motor.sh` en Termux ARM64 (servidor, no un teléfono) | Instala, enciende, terminal, herramientas y apagado correctos |
| Actualizar desde 0.9.144 y 0.8.99 | Conserva los datos y la firma |


El modelo de IA de las pruebas es simulado: no se gastó saldo. El motor, Termux y Debian son los auténticos.

## Pendiente

- Probar en un Samsung real, con un modelo real y tu clave.
- Android puede cerrar Termux si consume mucho en segundo plano, y en Samsung es frecuente. Quita a Termux y a NEXUS de las aplicaciones en suspensión.
- Servidores SSH: no hay conexión integrada. GitHub Actions se usa desde Code.
- Varios especialistas a la vez en la misma tarea: Hermes puede repartir trabajo entre ayudantes si activas «Agentes ayudantes», pero no se probó con un modelo real.
- Android 15 limita a unas 6 horas al día los servicios de este tipo. Al llegar, el motor se apaga bien y las tareas programadas esperan.
