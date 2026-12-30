# NEXUS RADAR: manual de configuración

El radar busca proyectos recién publicados en GitHub y otras fuentes, los puntúa en tu teléfono y te avisa de los que encajan contigo.
Funciona desde el primer momento, sin cuenta de GitHub y sin gastar tokens.

## Primeros pasos

1. Abre NEXUS y toca **Radar**, abajo.
2. Si aparece «Los avisos están desactivados», toca **Permitir avisos**.
3. Toca **Buscar ahora**. La primera búsqueda tarda unos minutos, porque GitHub solo permite 10 búsquedas por minuto sin cuenta.
   No recibirás avisos de lo que encuentre esa primera vez: queda guardado en la pantalla.

Desde ahí busca solo cada 30 minutos. En Samsung conviene que NEXUS esté en Ajustes → Batería → Límites de uso en segundo plano → **Aplicaciones
que nunca se suspenden**. Si no, Android puede retrasar las búsquedas varias horas.

## Las secciones

Las diez principales están siempre a la vista, en dos filas. No hay que deslizar nada.

| Sección | Para qué |
|---|---|
| Inicio | Buscar ahora, cifras del día, lo mejor, cuotas y estado de cada fuente |
| Para ti | Nueve listas de diez: hoy, 24 horas, semana, IA, Android, modelos locales, sin root, gratis y para NEXUS |
| Emergentes | Lo creado hace minutos u horas, tenga o no estrellas |
| Tendencias | Lo que gana estrellas, según mediciones de tu teléfono |
| Modelos IA | Modelos de Hugging Face y si cabrían en tu teléfono |
| APK | Archivos APK que existen de verdad, con su tamaño, huella y firma |
| NEXUS LAB | Proyectos que podrían mejorar esta aplicación |
| Favoritos | Lo que marcaste. Nunca se borra solo |
| Buscar | Buscar con tus palabras, en tu radar o en internet |
| Más | Recién publicados, Inteligencia artificial, Android, Comparar, Desarrolladores, Seguimientos, Mis radares, Historial, Mi perfil de intereses y Configuración |

## Las tarjetas

- **Número de la derecha**: tócalo para ver de dónde sale cada punto.
- **Punto de color**: si serviría en tu teléfono (más abajo).
- **Botones**: favorito, me interesa, no me interesa, analizar después, comparar y no volver a mostrar.
- **Vista compacta**: en el icono de filtros o en Configuración → Pantalla. Una línea por proyecto.

## Traducción al español

Las descripciones se traducen solas, dentro del teléfono y sin gastar tokens. Empieza por las tarjetas que estás viendo.

- La primera vez descarga el traductor de Google, unos 30 MB por idioma, **solo con Wi-Fi**. Si tienes prisa, toca «Descargar ahora».
- Después funciona sin internet. Cada texto se traduce una vez y se guarda.
- Dentro de un proyecto, «Ver texto original» enseña lo que escribió su autor.
- Es una traducción automática: puede tener errores. Los nombres de proyectos y tecnologías se conservan.

## El semáforo de compatibilidad

| Color | Significa |
|---|---|
| Verde | Cumple los requisitos que se pudieron comprobar, leyendo su APK o su ficha |
| Amarillo | Podría servir, pero falta comprobar algo o necesita algo más |
| Rojo | Incumple un requisito conocido |
| Gris | No hay datos para decidir |

Que una aplicación mencione Android no basta para el verde. **Compatible no significa seguro.**

En los modelos de IA se suma el tamaño real del archivo, el motor que lo ejecuta y la memoria de la conversación, y se compara con lo que Android deja
libre. Un modelo que pesa 5 GB no cabe en un teléfono de 8. Las cifras de memoria son estimaciones y así se marcan. La velocidad no se indica nunca, porque
solo se conoce midiéndola.

## Tendencias y crecimiento

Una cifra de «24 horas» solo aparece si NEXUS midió ese proyecto hace 24 horas. Si no, dice **Datos insuficientes**. Lo ganado «desde su creación» va aparte.
No hay porcentaje si partía de menos de diez estrellas. Dentro de cada proyecto hay un gráfico: arrastra el dedo para leer cada medición.

## APK

La sección separa tres cosas que no son lo mismo: APK **nuevas hoy**, APK **ya publicadas que NEXUS acaba de encontrar** y versiones preliminares.

- **Analizar** lee la APK por partes (unos 100 KB) y comprueba Android mínimo, arquitectura, permisos y certificado, sin descargarla.
- **Descargar desde la fuente original** abre el enlace del autor en tu navegador. NEXUS no la descarga ni la instala.
- El certificado dice quién la firmó. No demuestra que sea segura.

## Comparar

Mantén pulsada una tarjeta o toca el icono de las dos flechas, hasta cinco proyectos. La tabla se desliza hacia los lados. **¿CUÁL ME CONVIENE?** elige con
reglas a la vista y explica por qué; no gasta. Si quieres, puedes pedir además la opinión de la IA, viendo antes el coste máximo.

## Buscar

Escribe como hablas: «aplicaciones Android con IA sin root», «modelos GGUF para 8 GB de RAM», «proyectos publicados hace menos de una hora». NEXUS enseña
cómo lo entendió. **Buscar en mi radar** mira lo que ya está en el teléfono. **Buscar en internet** pregunta a tus fuentes activadas y dice de dónde sale cada
resultado.

## Cada cuánto busca

| Modo | Frecuencia |
|---|---|
| Manual | Solo cuando pulsas |
| Eco | Unos 60 minutos |
| Normal | Unos 30 minutos (el inicial) |
| Rápido | Unos 15 minutos, el mínimo que permite Android |
| Radar activo | Cada 1, 2 o 5 minutos, solo con la pantalla del radar abierta |

Ningún modo es instantáneo. GitHub tarda uno o dos minutos en enseñar un proyecto nuevo en sus búsquedas y entre 30 segundos y 6 horas en publicar la
actividad de un desarrollador. En Inicio ves el **retraso típico** medido en tu teléfono.

## Crear un radar propio

En **Mis radares → Crear radar** pon un nombre y palabras clave en inglés separadas por comas, por ejemplo `ai keyboard, gboard alternative`. Con eso basta.
También puedes limitar por palabras excluidas, lenguaje, categorías, estrellas, fecha, autor, licencia, Android, APK, frecuencia y tipo de aviso.

O díselo a NEXUS: «avísame cuando aparezca un nuevo teclado con IA».

## Avisos

| Prioridad | Cuándo |
|---|---|
| Crítica | Coincide con un tema que marcaste como crítico, o con un radar tuyo de prioridad máxima |
| Alta | Más de 85 puntos |
| Media | Entre 70 y 85 puntos, o un aviso especial |
| Baja | El resto: no suena, queda para el resumen |

Los temas críticos se eligen en **Más → Mi perfil de intereses**. Todo lo demás, en Configuración: los umbrales, desde qué prioridad suena, el máximo por hora
(6 al principio) y las horas de silencio (de 22:00 a 7:00).

Los **avisos especiales** se encienden y apagan uno a uno: agente para Android, modelo pequeño, alternativa gratuita, APK de lo que sigues, crecimiento rápido,
similar a PixelBoard y mejora para NEXUS.

Cada aviso trae Guardar, Seguir y Más. Android solo enseña tres botones a la vez: **Más** los cambia por Abrir, Analizar y Silenciar.

## La puntuación

Son ocho puntuaciones independientes de 0 a 100, que juntas dan el total: relevancia personal (30), novedad (15), utilidad práctica (15), compatibilidad (15),
crecimiento (10), madurez técnica (5), documentación (5) y potencial para NEXUS (5). Lo que no se pudo comprobar no cuenta, ni a favor ni en contra.

También resta, siempre con motivo: repositorios vacíos, descripciones copiadas, spam, enlaces acortados, proyectos abandonados, copias (forks), listas o prácticas de clase
y lo que no tiene que ver con tus temas. **No mide seguridad**: un proyecto de 95 puntos puede tener riesgos.

## NEXUS LAB

Clasifica lo encontrado en 17 áreas, como control táctil, OCR, memoria o ahorro de tokens. En cada una dice qué falla hoy en NEXUS y qué mejoraría.
**GENERAR INSTRUCCIÓN PARA CLAUDE CODE** prepara un texto para copiar, con enlaces fijados a la versión revisada. NEXUS nunca cambia su propio código.

## Tu perfil de intereses

En **Más → Mi perfil de intereses** decides si aprende de lo que haces (viene apagado). Puedes ver cada rasgo aprendido, subirlo, bajarlo u olvidarlo, exportar
el perfil o borrarlo entero. Todo se queda en el teléfono.

## Ficha, análisis y gasto

- **Hacer la ficha**: lee README, licencia, permisos y versiones. Gratis. Cada dato dice si está confirmado (✓), lo dice el autor (💬), es una estimación (≈)
  o no está disponible (–).
- **Resumen rápido** (hasta 250 tokens) y **Análisis completo** (hasta 800): usan OpenUncensored. Antes de gastar ves el coste máximo y confirmas.

El radar tiene su propio límite, US$0.20 al mes y US$0.02 al día, dentro del límite general de NEXUS. Un proyecto que no cambió no se vuelve a pagar. Si
cambió, solo se envía lo nuevo. El análisis automático viene apagado.

## Cuenta de GitHub (opcional)

Sin cuenta tienes 60 consultas por hora y 10 búsquedas por minuto; suele bastar. Si sigues a más de 15 personas o proyectos, un permiso de solo lectura lo
sube a 5000:

1. En github.com: Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token.
2. En «Repository access» elige **Public repositories (read-only)** y no marques ningún permiso.
3. Copia el texto y pégalo en NEXUS → Radar → Configuración → Cuenta de GitHub.

Se guarda cifrado y solo viaja a `api.github.com`. No lo envíes por ningún chat. NEXUS no usa nunca el permiso de Termux.

## Órdenes por texto o voz

- «Busca proyectos de IA publicados hoy»
- «Busca aplicaciones Android que funcionen sin root»
- «Encuentra modelos de IA para celulares con 8 GB de RAM»
- «Busca una alternativa gratuita a esta aplicación» (desde la burbuja, con la aplicación abierta)
- «Avísame cuando se publique una nueva APK de este proyecto»
- «Sigue al desarrollador HeliBorg en GitHub»
- «Muéstrame proyectos que puedan mejorar tu memoria»
- «¿Qué proyectos interesantes aparecieron mientras dormía?»
- «Muéstrame los mejores proyectos de hoy»
- «Encuentra modelos de IA que funcionen en mi celular»
- «Investiga los nuevos modelos publicados en Hugging Face»
- «Muéstrame las APK nuevas»
- «Avísame cuando aparezca una APK»
- «Encuentra herramientas para mejorar tu propio funcionamiento»
- «Analiza este repositorio y dime si me conviene» (la única que gasta)
- «Compara estos tres proyectos»
- «Genera una instrucción para Claude que integre esta característica»

## Lo que nunca hace

No descarga ni instala APK ni modelos, no ejecuta proyectos, no cambia el código de NEXUS y no envía tus preferencias a nadie. GitHub y las demás fuentes sí reciben las
palabras que buscas.
