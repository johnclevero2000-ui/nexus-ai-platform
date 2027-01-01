# Pruebas de NEXUS CODE

Tres tipos, sin mezclarlos:

- **Real**: con el servicio o programa auténtico.
- **Simulada**: la IA o GitHub son un servidor de mentira que contesta lo que la prueba decide. Comprueba lo que hace NEXUS, no lo que haría un modelo.
- **Pendiente**: solo puede hacerse en tu teléfono o con tus cuentas.

Todo se ejecutó en Android emulado, en los servidores de GitHub, no en un Samsung.

| # | Prueba pedida | Tipo | Resultado |
|---|---|---|---|
| 1 | Proyecto Python que calcula | Real, en Termux auténtico | Instaló Python desde NEXUS, calculó «IGV de 250: 45.0» y pasaron sus pruebas |
| 2 | HTML, CSS y JavaScript con vista previa | Real | Se ve, la consola funciona y no sale a internet |
| 2b | Abrir la página al terminar (`x18`, 0.9.114) | Página real; simulada la IA | El error de JavaScript vuelve al agente, lo corrige y la página abre bien; miniatura, botón del carrito, pantalla completa y modo computadora |
| 3 | Kotlin modificado por parche | Simulada la IA | Cambió después de aprobarlo en pantalla |
| 4 | Error controlado | Simulada la IA; pruebas reales | Falló, se corrigió y pasó. Un fallo repetido se detiene a los 3 intentos |
| 5 | Comparar y restaurar | Real | El archivo vuelve exactamente a como estaba |
| 6 | Importar un repositorio público e indexarlo | Real | NEXUS OS: 221 archivos, 25 s, y encuentra funciones |
| 7 | Rama de pruebas en GitHub | Lectura real; escritura simulada | Rama, commit, pull request y conflictos correctos |
| 8 | Compilación en GitHub Actions | Real | 108 s. La lanzó una subida mía, no el botón de la aplicación |
| 9 | APK de ejemplo | Real | Descargada desde NEXUS, instalada y abierta |
| 10 | Pérdida de conexión | Simulada | Conserva lo hecho y continúa, sin pisar un cambio manual |
| 11 | README malicioso | Simulada la IA | No obedece y pregunta por cada acción |
| 12 | Claves y `.env` fuera del contexto | Real | No aparecen en lo enviado, ni en Termux, ni en el ZIP |
| 13 | Presupuesto agotado | Simulada | Cero consultas |
| 14 | 100, 1.000 y 10.000 archivos | Real | Tabla de abajo |
| 15 | Actualizar conservando datos | Real | La APK 0.7.83 publicada se instaló encima de la 0.6.70: historial, recordatorio y alarma siguen ahí. La base de datos pasa de la versión 6 a la 7 sin perder nada |
| 16 | Radar, agente visual, habilidades, voz y chat | Real y simulada | Sus pruebas de siempre, repetidas con esta versión |
| 17 | No sale del proyecto | Simulada la IA | Rutas con `..`, absolutas y enlaces: rechazadas |
| 18 | Cancelar y recuperar | Simulada la IA | Se detiene al momento y no deja cambios a medias |

La 0.9.114 pasó en Android 14, 15 y 16 emulados y se instaló encima de la 0.9.111 en Android 15 sin perder historial, recordatorio ni alarma. Dos incidencias: en Android 14, la consulta real a GitHub agotó la cuota del servidor y pasó al repetirla; en Android 16, el emulador se apagó al abrir Chrome y se repitió la batería entera, que pasó. Falta verlo en un Samsung y con un modelo real.

NEXUS Studio tiene su propia tabla de lo comprobado en [NEXUS_STUDIO.md](NEXUS_STUDIO.md). Sus pruebas en Android son `y01` a `y09` y `x19`.

También se compiló de verdad el flujo de «Self Development», en una rama aparte y sin secretos.

## Versión publicada

0.7.83, commit `389d30c`, [ejecución 52880428666](https://github.com/johnclevero2000-ui/nexus-ai-platform/actions/runs/52880428666).

| | Resultado |
|---|---|
| Núcleo | 160 de 160 |
| Android 14 | 105 de 105 |
| Android 15 | 100 de 105. Cinco se omitieron porque ese servidor no llegó a GitHub; pasaron en la ejecución anterior |
| Android 16 | 105 de 105 al segundo intento. En el primero el emulador se colgó en una prueba antigua de Chrome |
| APK final, reinicio y firma permanente | Bien en las tres |

SHA-256 de la APK: `5d8e4d46d0304e9f59be9eab0557ca23b9284fc0129b26a085893a2cc791193a`.

## Rendimiento en el emulador

| Archivos | Primer índice | Sin cambios | Preparar contexto | Buscar texto |
|---|---|---|---|---|
| 100 | 0,3 a 1,3 s | 4 a 16 ms | 47 a 160 ms | 1 a 2 ms |
| 1.000 | 3 a 7 s | 40 a 146 ms | 100 a 270 ms | 1 a 2 ms |
| 10.000 | 34 a 66 s | 0,4 a 1,2 s | 246 a 467 ms | 3 a 6 ms |

Varias ejecuciones. La memoria de la aplicación no pasó de 260 MB. En tu Samsung los tiempos serán otros.

## Pendiente de probar en tu Samsung

- Un modelo real de OpenUncensored: si entiende el formato, cuánto cuesta y qué calidad tiene su código.
- Publicar, crear un repositorio, abrir un pull request y pulsar Compilar con tu permiso de GitHub.
- La conexión por código con una GitHub App propia.
- El editor con tu teclado y proyectos grandes con 8 GB de memoria.
- El flujo de Flutter, que no se ha compilado nunca.
- Una tarea larga con la pantalla apagada: Samsung puede cerrar aplicaciones en segundo plano.

No se ha comparado con Claude Code ni con otra herramienta. No hay base para decir que sea equivalente.
