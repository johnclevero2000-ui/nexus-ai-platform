# NEXUS RADAR 2.0: informe de pruebas y consumo

30 de diciembre de 2026.

## Qué versión se probó

**0.6.70**, commit `1e021b3`, publicada como Release con la firma permanente.

- 126 de 126 pruebas de código.
- Android 15 y 16 emulados: 88 de 88 en cada uno. Android 14: 86 bien y 2 omitidas, porque GitHub agotó la cuota de ese servidor. Esas dos (la ficha de una aplicación
  real y leer su APK) pasaron en Android 15 y 16.
- En los tres se recorrió además la APK final, la misma que se descarga, con proyectos reales, y se comprobó un reinicio.
- **Nada de esto se hizo en un Samsung.**

En la tanda anterior a esta, el emulador de Android 16 se quedó colgado en una prueba de Chrome ajena al radar. En la publicada, esa prueba pasó.

## Las 26 comprobaciones pedidas

«Real» usa el servicio auténtico. «Simulado» usa un GitHub o Hugging Face falso dentro del emulador, para provocar lo que no se puede provocar en el de verdad.

| # | Comprobación | Resultado | Tipo |
|---|---|---|---|
| 1 | Traducción automática al español | Bien: inglés y chino, con los nombres propios sin tocar. A veces es literal | Real |
| 2 | Traducción sin conexión | Bien, una vez descargado el idioma | Emulador |
| 3 | Búsqueda en GitHub | Bien, sin cuenta: unos 1.080 proyectos en la primera | Real |
| 4 | Búsqueda en Hugging Face | Bien en sus 23 temas | Real |
| 5 | Detección de modelos | Bien: distingue oficiales, cuantizaciones, ajustes y conversiones | Real |
| 6 | Detección de APK | Bien. Leyó por dentro la de NEXUS (101 KB de 33.695) y la de HeliBoard (99 KB de 21.922) | Real |
| 7 | Compatibilidad | Bien el cálculo. **Ningún modelo se ha ejecutado de verdad** | Emulador de 3 GB |
| 8 | Clasificación personalizada | Bien | Simulado |
| 9 | Top 10 | Bien, también en la APK final con proyectos reales | Ambos |
| 10 | Comparador | Bien sin IA. La redacción con IA, solo con un proveedor simulado | Simulado |
| 11 | Tendencias históricas | Bien: cada periodo usa una medición propia | Simulado |
| 12 | Cero estrellas | Entran en Emergentes | Ambos |
| 13 | Sin mediciones anteriores | Dice «datos insuficientes» y separa lo ganado desde la creación | Ambos |
| 14 | Duplicados | Bien | Simulado |
| 15 | Alertas repetidas | Bien: no se repiten | Simulado |
| 16 | Primera sincronización | Bien, sin avalancha de avisos | Ambos |
| 17 | Fallos de conexión | Bien. Además, si un servicio cae, los demás siguen | Red apagada en el emulador |
| 18 | Límites de GitHub | Bien. También pasó con el GitHub real, y esperó | Ambos |
| 19 | Consumo de tokens | 0 al buscar, traducir, puntuar, comparar y avisar | Emulador |
| 20 | Protección de credenciales | Bien: cifradas y fuera de la copia, los registros y el código | Emulador |
| 21 | Pantalla apagada | Bien. El ahorro profundo de Android (Doze) no se probó | Emulador |
| 22 | Reinicio | Bien: los trabajos siguen programados | Emulador, APK final |
| 23 | Migración | La base de datos pasa a la versión 6 con proyectos, favoritos, memoria y habilidades. **No se instaló la 0.6.70 encima de tu 0.5.57** | Emulador |
| 24 | Funciones anteriores | Sus pruebas pasan | Emulador |
| 25 | 1.000 y 10.000 resultados | Bien; tiempos abajo | Emulador |
| 26 | Memoria y batería | Memoria medida; **batería sin medir** | Parcial |

## Estado de cada función

**Verificado con servicios reales:** GitHub, Hugging Face, F-Droid, GitLab, Hacker News, siete canales RSS, buscador único, traducción y lectura de APK por partes.

**Verificado solo en emulador, con datos simulados:** avisos con sus botones, temas críticos, seguimientos, comparador, perfil de intereses, copia de seguridad, instrucción para
Claude Code y órdenes escritas.

**Implementado, sin verificar:**

- Codeberg: rechazó siempre al servidor de pruebas.
- Hacer una foto con la cámara desde el asistente visual. Leer una imagen ya guardada sí se probó.
- Calidad de la redacción de la IA con un modelo auténtico.

**Pendiente en tu Samsung:** actualizar encima de tu versión, órdenes dictadas, avisos con la pantalla bloqueada durante horas, batería y ejecutar un modelo que
aparezca en verde.

**Requiere credenciales tuyas:** clave de OpenUncensored para los análisis; permiso de solo lectura de GitHub, opcional, para tener más cuota. La API de Product Hunt necesita cuenta
propia: se usa su canal público en su lugar.

## Consumo medido

En los emuladores de Android 14, 15 y 16, con la variante de pruebas, sin optimizar.

| | Medida |
|---|---|
| Tokens de buscar, traducir, puntuar, comparar y avisar | 0 |
| Consultas por búsqueda periódica | Entre 8 y 16 |
| Duración de cada una | Entre 10 y 19 segundos |
| CPU de cada una | Entre 1,0 y 3,2 segundos |
| Datos recibidos en cada una | Entre 72 y 399 KB |
| Datos al día en modo Normal (cálculo) | Entre 4 y 20 MB |
| Primera búsqueda completa | Unos 2 minutos |
| Retraso típico entre que se crea un proyecto y NEXUS lo ve | Entre 48 y 74 segundos, buscando en ese momento |
| Base de datos | 1,8 MB tras la primera búsqueda; 5 MB con 10.000 proyectos |
| Abrir la lista con 10.000 proyectos | Entre 6 y 8 ms |
| Buscar una palabra entre 10.000 | Entre 9 y 14 ms |
| Buscar con palabras normales entre 10.000 | Entre 0,6 y 0,8 segundos |
| Top 10 entre 10.000 | Entre 0,3 y 0,4 segundos |
| Memoria con 10.000 proyectos | Entre 345 y 395 MB |
| Tamaño de la APK | 36,4 MB |
| Batería | Sin medir: hace falta un teléfono real |

Los datos no incluyen los idiomas de traducción, que se descargan una vez.
