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
| 15 | Actualizar conservando datos | Real, base de datos | De la versión 6 a la 7 sin perder nada |
| 16 | Radar, agente visual, habilidades, voz y chat | Real y simulada | Sus pruebas de siempre, repetidas con esta versión |
| 17 | No sale del proyecto | Simulada la IA | Rutas con `..`, absolutas y enlaces: rechazadas |
| 18 | Cancelar y recuperar | Simulada la IA | Se detiene al momento y no deja cambios a medias |

También se compiló de verdad el flujo de «Self Development», en una rama aparte y sin secretos.

## Rendimiento en el emulador

| Archivos | Primer índice | Sin cambios | Preparar contexto | Buscar texto |
|---|---|---|---|---|
| 100 | 0,7 s | 16 ms | 160 ms | 1 ms |
| 1.000 | 6,6 s | 146 ms | 270 ms | 2 ms |
| 10.000 | 56 s | 1,2 s | 467 ms | 6 ms |

La memoria de la aplicación no pasó de 240 MB. En tu Samsung los tiempos serán otros.

## Pendiente de probar en tu Samsung

- Un modelo real de OpenUncensored: si entiende el formato, cuánto cuesta y qué calidad tiene su código.
- Publicar, crear un repositorio, abrir un pull request y pulsar Compilar con tu permiso de GitHub.
- La conexión por código con una GitHub App propia.
- El editor con tu teclado y proyectos grandes con 8 GB de memoria.
- El flujo de Flutter, que no se ha compilado nunca.
- Una tarea larga con la pantalla apagada: Samsung puede cerrar aplicaciones en segundo plano.

No se ha comparado con Claude Code ni con otra herramienta. No hay base para decir que sea equivalente.
