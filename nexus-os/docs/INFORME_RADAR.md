# NEXUS RADAR: informe de pruebas y consumo

30 de diciembre de 2026.

## Qué versión se probó

**0.5.57**, commit `ba3cc2a`, publicada como Release: 109 de 109 pruebas de código y 76 de 76 en cada uno de Android 14, 15 y 16, sin repetir ninguna. En los tres se
comprobó también la APK final y un reinicio. Todo en emuladores, no en un Samsung.

Antes hubo varias rondas con fallos sueltos. Casi todos eran del montaje de pruebas: un aviso del emulador que tapaba la pantalla y esperas demasiado cortas. Uno era un
defecto real: con la captura activa, NEXUS leía el reloj y el contador de la barra de estado y releía sin necesidad una pantalla que no había cambiado. Está corregido.

## Las 25 comprobaciones

«Real» usa internet de verdad. «Simulado» usa un GitHub falso dentro del emulador, para provocar lo que no se puede provocar en el auténtico.

| # | Comprobación | Resultado | Tipo |
|---|---|---|---|
| 1 | Conexión con GitHub público | Bien, sin cuenta | Real |
| 2 | Repositorios nuevos | Bien: unos 1.600 guardados; retraso típico medido, entre 51 y 101 segundos | Real |
| 3 | Versiones nuevas | Bien, también preliminares | Simulado |
| 4 | APK | Bien: detectadas en proyectos reales; aviso de APK nueva o añadida tarde, simulado | Ambos |
| 5 | Seguir desarrolladores | Alta real; aviso de repositorio nuevo, simulado | Ambos |
| 6 | Filtros | Bien | Simulado |
| 7 | Crecimiento de estrellas | Bien, con «Datos insuficientes» si faltan mediciones | Simulado |
| 8 | Avisos sin duplicar | Bien | Simulado |
| 9 | Primera vez sin avalancha | Bien: cero avisos. 60 proyectos de golpe dieron 3 avisos | Ambos |
| 10 | Sin IA | Bien, con la clave borrada | Real |
| 11 y 12 | Perder y recuperar la conexión | Bien: se apagó la red del emulador; ninguna consulta mientras tanto | Red real, GitHub simulado |
| 13 | HTTP 403 y 429 | Bien: 6 sincronizaciones hicieron 1 consulta | Simulado |
| 14 | Cuota agotada | Bien. También ocurrió con el GitHub real y esperó | Ambos |
| 15 | Reinicio | Bien: el trabajo sigue programado. No se esperó a que se ejecutara después | Emulador |
| 16 | Quitar el permiso de avisos | Bien: la APK final sigue abriendo y lo explica | Emulador |
| 17 | Favoritos | Sobreviven a la limpieza y a la copia de seguridad | Emulador |
| 18 | Actualizar desde tu versión | La base de datos 4 pasa a 5 conservando recuerdos y habilidades | Emulador |
| 19 | Instrucciones maliciosas | Bien: la orden escondida en un README no llega a la IA y se señala | Simulado |
| 20 | Límite de tokens | Bien: con el presupuesto agotado no sale ninguna petición | IA simulada |
| 21 | Pantalla apagada | Bien, fuera del ahorro profundo de Android (Doze), que no se probó | Emulador |
| 22 | Batería y memoria | Memoria y CPU medidas; **batería sin medir** | Parcial |
| 23 | Análisis en español | El recorrido funciona; **la calidad con un modelo real no se probó** | IA simulada |
| 24 | Instrucción para Claude | Bien, y sin gastar | Simulado |
| 25 | Funciones anteriores | Las 53 pruebas previas pasan | Emulador |

Otras fuentes con su servicio real: Hugging Face, F-Droid, GitLab, Hacker News y cuatro RSS respondieron. **Codeberg rechazó siempre** al servidor de pruebas por
cuota. La traducción en el teléfono funcionó. El permiso opcional de GitHub y los resúmenes redactados por IA están sin probar.

## Consumo medido

En los emuladores de Android 14, 15 y 16, con la variante de pruebas, sin optimizar.

| | Medida |
|---|---|
| Tokens de buscar, medir, puntuar y avisar | 0 |
| Consultas por sincronización periódica | 14 |
| Duración de cada una | Entre 12 y 19 segundos |
| CPU de cada una | Entre 0,8 y 2,5 segundos (en la 0.5.52, entre 9 y 34) |
| Datos de cada una | Entre 128 y 347 KB |
| Datos al día en modo Normal (cálculo) | Entre 6 y 17 MB |
| Primera búsqueda completa | Unos 2 minutos |
| Base de datos tras la primera búsqueda | 2,1 MB |
| Memoria antes y después de la primera búsqueda | De 245 a 254 MB, de 211 a 219 y de 259 a 273 |
| Tamaño de la APK | 34,5 MB; la 0.4.48 ocupaba 17,1. La diferencia es sobre todo la traducción en el teléfono |
| Batería | Sin medir: hace falta un teléfono real |

La mejora de CPU mezcla dos causas: el cálculo es unas 11 veces más rápido (de 1.590 a 145 ms con 1.558 proyectos en una computadora) y el servidor de pruebas también es
más rápido.

Un resumen rápido de prueba envía unos 600 tokens y recibe hasta 250. El coste depende del modelo, y NEXUS lo enseña antes de gastar.
