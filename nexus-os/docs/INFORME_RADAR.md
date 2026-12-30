# NEXUS RADAR: informe de pruebas y consumo

30 de diciembre de 2026.

## Qué versión se probó

| Versión | Commit | Pruebas de código | Android 14 | Android 15 y 16 |
|---|---|---|---|---|
| **0.5.52**, la que se puede instalar | `7bf1d22` | 109 de 109 | 76 de 76, más la APK final y un reinicio | Sin probar |
| Siguiente, en la rama `nexus-os` | `e5b9bb5` | 109 de 109 | Sin compilar ni probar | Sin probar |

La siguiente versión hace la clasificación unas 11 veces más rápido, enseña la última ficha guardada al abrir un proyecto y espera a GitHub una vez en las búsquedas a
mano. GitHub Actions rechazó compilarla: la cuenta llegó al límite de uso incluido para repositorios privados.

## Las 25 comprobaciones

«Real» usa internet de verdad. «Simulado» usa un GitHub falso dentro del emulador, para provocar lo que no se puede provocar en el auténtico.

| # | Comprobación | Resultado | Tipo |
|---|---|---|---|
| 1 | Conexión con GitHub público | Bien, sin cuenta | Real |
| 2 | Repositorios nuevos | Bien: 908 guardados; retraso típico medido, 66 segundos | Real |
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

Otras fuentes con su servicio real: Hugging Face, F-Droid, GitLab, Hacker News y cuatro RSS respondieron. **Codeberg rechazó las dos veces** al servidor de pruebas
por cuota. La traducción en el teléfono funcionó. El permiso opcional de GitHub y los resúmenes redactados por IA están sin probar.

## Consumo medido

| | Medida |
|---|---|
| Tokens de buscar, medir, puntuar y avisar | 0 |
| Consultas por sincronización periódica | 15 y 16 |
| Datos por sincronización periódica | 200 y 595 KB |
| Datos al día en modo Normal (cálculo) | Entre 10 y 28 MB |
| Base de datos tras la primera búsqueda | 2,2 MB |
| Memoria antes y después de la primera búsqueda | 240 y 259 MB |
| CPU por sincronización, 0.5.52 | 9 y 34 segundos |

CPU y memoria se midieron con la variante de pruebas, sin optimizar y en un emulador: tu Samsung gastará menos. Aun así 34 segundos eran demasiados. El cálculo que
los causaba pasó de 1.590 a 145 ms con 1.558 proyectos reales en una computadora; falta volver a medirlo en Android.

Un resumen rápido de prueba envía unos 600 tokens y recibe hasta 250. El coste depende del modelo, y NEXUS lo enseña antes de gastar.
