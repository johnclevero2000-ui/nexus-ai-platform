# NEXUS RADAR: manual de configuración

El radar busca proyectos recién publicados en GitHub y otras fuentes, los puntúa en tu teléfono y te avisa de los que encajan contigo.
Funciona desde el primer momento, sin cuenta de GitHub y sin gastar tokens.

## Primeros pasos

1. Abre NEXUS y toca **Radar**, abajo.
2. Si aparece «Los avisos están desactivados», toca **Permitir avisos**.
3. Toca **Buscar ahora**. La primera búsqueda tarda entre dos y tres minutos, porque GitHub solo permite 10 búsquedas por minuto sin cuenta.
   No recibirás avisos de lo que encuentre esa primera vez: queda guardado en la pantalla.

Desde ahí busca solo cada 30 minutos. En Samsung conviene que NEXUS esté en Ajustes → Batería → Límites de uso en segundo plano → **Aplicaciones
que nunca se suspenden**. Si no, Android puede retrasar las búsquedas varias horas.

## Las pestañas

| Pestaña | Para qué |
|---|---|
| Inicio | Estado, próxima búsqueda, cifras del día, cuota de GitHub y gasto |
| Recién publicados | Lo creado hace menos de 14 días |
| Tendencias | Lo que gana estrellas más rápido, según mediciones de tu teléfono |
| Inteligencia artificial, Android | Lo mismo, por tema |
| Desarrolladores | Seguir a personas u organizaciones de GitHub |
| Seguimientos | Proyectos de los que quieres cada versión y cada APK |
| Favoritos | Lo que marcaste. Nunca se borra solo |
| Mis radares | Encender, editar o crear radares |
| Mejoras para NEXUS | Proyectos útiles para esta aplicación, con propuesta e instrucción para Claude |
| Historial | Novedades, análisis y consultas |
| Configuración | Todo lo demás |

En cada lista puedes buscar al instante, filtrar y ordenar con el icono de la derecha, y mantener pulsados varios proyectos para compararlos.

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

Solo suena lo que llega a 75 puntos, como mucho 6 por hora y nunca entre las 22:00 y las 7:00. Todo eso se cambia en Configuración. Si hay muchas novedades
a la vez, recibes dos avisos y un grupo. Cada tipo de aviso tiene su canal, con su sonido y su vibración.

## La puntuación

Suma tus intereses (30), novedad (20), crecimiento (15), compatibilidad (15), documentación (10) y versiones (10). Al abrir un proyecto ves cada parte, su
motivo y los datos que faltan. **No mide seguridad**: para eso está la revisión de riesgos, aparte y parcial.

## Ficha, análisis y gasto

- **Hacer la ficha**: lee README, licencia, permisos y versiones. Gratis. Cada dato dice si está confirmado (✓), lo dice el autor (💬), es una estimación (≈)
  o no está disponible (–).
- **Resumen rápido** (hasta 250 tokens) y **Análisis completo** (hasta 800): usan OpenUncensored. Antes de gastar ves el coste máximo y confirmas.

El radar tiene su propio límite, US$0.20 al mes y US$0.02 al día, dentro del límite general de NEXUS. Un proyecto que no cambió no se vuelve a pagar. Si
cambió, solo se envía lo nuevo. El análisis automático viene apagado.

## Traducción gratis (opcional)

En Configuración puedes activar la traducción de descripciones al español. Se hace dentro del teléfono y descarga una vez un modelo de Google de unos 30 MB.
Sin ella, el radar pone una frase corta en español hecha con lo que sabe del proyecto, y el texto original debajo.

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
- «Analiza este repositorio y dime si me conviene» (la única que gasta)
- «Compara estos tres proyectos»
- «Genera una instrucción para Claude que integre esta característica»

## Lo que nunca hace

No descarga ni instala APK, no ejecuta proyectos, no cambia el código de NEXUS y no envía tus preferencias a nadie. GitHub y las demás fuentes sí reciben las
palabras que buscas.
