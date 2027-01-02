# NEXUS Studio

Crear lo que imagines, página o bot, desde el teléfono y dentro de **Code**. Las plantillas, el editor visual y el simulador no gastan saldo ni necesitan internet. Lo que no venga hecho lo construye la IA por partes, y siempre enseña antes su coste máximo.

## Construir lo que imagines

**Code → Herramientas → Construir.** También se abre sola al crear un proyecto con «Lo que tú imagines», al crear un bot con una idea o al decir «crea una página web que…».

1. Cuenta la idea con tus palabras. No hay lista cerrada: un juego, un panel, un mapa, una lección diaria…
2. **Preparar plan** hace una consulta y la divide en partes. Te dice qué hará cada una, qué necesita y qué no se podrá. No cambia archivos.
3. **Construir** una parte, o **Construir todo**. Cada parte es una tarea del agente con tu límite de gasto, y se prueba al terminar: la página se abre y las pruebas del bot o del servidor se ejecutan. Si algo no queda bien, se detiene y lo dice.
4. **Añadir** otra parte cuando quieras: un comando nuevo, una sección, una función. Escribirla no gasta.

### Internet, claves y servicios de pago

- Nada usa internet ni claves hasta que tú lo permites, sitio por sitio. El agente puede pedirlo, pero no concedérselo: los permisos se guardan fuera del proyecto y no puede escribir `permisos.json`.
- Si un servicio cobra, la IA lo avisa. Es una pista suya: compruébalo en la página del servicio.
- De una clave solo se escribe aquí el nombre. El valor va en el archivo `.env` de Termux.
- Sin clave o sin internet se prueba con respuestas de ejemplo, en `ejemplos/`. Una prueba con ejemplos no demuestra que el servicio real conteste igual.

### Páginas con servidor propio

Una página sola no puede esconder una clave ni guardar datos de varias personas. Si una parte lo necesita, se añade la carpeta `servidor/`: Node.js, sin dependencias. En la vista previa sus rutas contestan con ejemplos; las de verdad, al arrancarlo en Termux con las órdenes que da **Construir**. Así lo ves solo tú: para abrirlo a otras personas hace falta un alojamiento con Node.js.

## Páginas

**Code → Proyectos → Crear proyecto → Página web.** Elige tienda, página de presentación, portafolio o página vacía, los colores y, si quieres, el WhatsApp para pedidos.

### Diseñar con el dedo

**Code → Resumen → Diseñar**, o di «diseña mi página».

- Toca un texto, una foto, un producto o una sección. Abajo aparecen sus campos.
- Las flechas lo mueven; también se puede duplicar, quitar, alinear y cambiar de color. No hace falta arrastrar.
- **En: …** elige lo que lo contiene. Desde «Producto» cambias foto, nombre, descripción y precio a la vez.
- **Añadir sección:** portada, catálogo con carrito, servicios, galería, texto, preguntas, contacto y formulario.
- **Colores:** seis combinaciones legibles, color principal y letra.
- Menú ⋮: WhatsApp y moneda, ver la página, abrir el código o cambiarla por una plantilla. Antes de reemplazar algo te dice qué archivos son.
- **Deshacer** devuelve el archivo exactamente a como estaba. También está en Historial.

El diseño y el código son el mismo archivo. Solo se cambia el trozo que tocas; tu CSS, tu JavaScript y tus comentarios no se vuelven a generar. Lo que dibuja el JavaScript no aparece al diseñar: eso se cambia en el código.

Las fotos se reducen a 1280 puntos y pierden los datos de la cámara, incluida la ubicación.

### Qué hace el carrito

Guarda el pedido en el navegador de quien compra y abre WhatsApp con el mensaje escrito. **No cobra, no envía nada por su cuenta y la página lo dice.** Sin número de WhatsApp avisa de que falta.

## Pedir ayuda solo sobre una parte

En el editor, el botón de la estrella usa lo que tengas seleccionado o, si no hay nada, la función donde está el cursor. En **Diseñar**, el botón **Pedir a la IA** usa el elemento elegido.

Explicar, completar, corregir, refactorizar u otra cosa: es una sola consulta con ese trozo y lo de alrededor. Ves la diferencia, puedes aceptar solo una parte, y nada se aplica sin tu toque. Si mientras tanto cambiaste esa parte, se queda tu versión.

**Explorador → ⋮ → Proteger de la IA** impide que el agente o la ayuda cambien un archivo o carpeta. Todavía pueden leerlo.

Si al agente le pides algo muy corto, como «crea una página web», primero te pregunta lo que falta. Preguntar no gasta.

## Bots

**Code → Herramientas → Bots → Crear bot**, o di «crea un bot de Telegram para…».

| Canal | Tipo | Ten en cuenta |
|---|---|---|
| Telegram | Oficial | Lo más sencillo. Funciona desde Termux |
| WhatsApp oficial | API de Meta | Necesita cuenta de Meta y un servidor con https. Sin grupos, y solo 24 horas desde el último mensaje de la persona |
| WhatsApp con Baileys | No oficial | WhatsApp puede bloquear el número. Nunca uses el tuyo principal ni envíes mensajes masivos |

Primero cuentas qué quieres que haga. Después puedes marcar extras ya hechos, que no gastan: lista compartida, clima, mensaje diario, gastos, recordatorios, notas, archivos, respuestas con IA, adivina el número, trivia, encuestas, sorteos, bienvenida y moderación de grupos, catálogo, respuestas fijas y horario. Los que un canal no admite salen apagados con el motivo.

Lo que se programe puede usar conversaciones por pasos, botones, encuestas, fotos, vídeos, audios, stickers, archivos y ubicaciones, memoria, internet aprobado, la IA del bot y tareas programadas. Donde un canal no tiene botones se responde con el número de la opción. Las tareas solo escriben a quien las activa con `/avisos`.

Un bot hecho con una versión anterior enseña **Actualizar bot**: añade todo esto y conserva lo que cambiaste.

1. **Simular** habla con el bot en el teléfono, sin cuenta ni internet. También envía fotos, audios, archivos y ubicaciones de muestra, y sus botones se pulsan. Repite la conversación con el código de ese momento, así que al cambiarlo ves el efecto.
2. **Probar** ejecuta sus pruebas.
3. **Configurar** cambia funciones y textos. Lo que editaste tú o la IA se respeta y se enumera.
4. **Construir con IA** añade comandos nuevos o lo que imagines, por partes. Esto sí gasta.
5. **Ponerlo en marcha en Termux** copia el bot a su propia carpeta y enseña las órdenes. Lo arrancas tú. Al copiarlo de nuevo se conservan tu `.env`, su sesión y su memoria.

Las claves del bot van solo en su `.env`, dentro de Termux. NEXUS no las pide, no las ve y no comparte la suya. Un bot con IA usa una clave propia y un máximo diario.

## Qué está comprobado

| | Editar | Ver o simular | Compilar en el teléfono | Compilar en la nube | Probado en dispositivo |
|---|---|---|---|---|---|
| Página web | Verificado | Verificado | No aplicable | No aplicable | Android emulado. Falta un Samsung |
| Bot de Telegram | Verificado | Verificado en simulador | No aplicable | No aplicable | Arranca en Termux emulado. Falta tu cuenta |
| Bot de WhatsApp oficial | Verificado | Verificado en simulador | No aplicable | No aplicable | Pendiente: necesita cuenta y servidor |
| Bot de WhatsApp con Baileys | Verificado | Verificado en simulador | No aplicable | No aplicable | Pendiente: necesita un número |
| Android nativo (Kotlin) | Verificado | No aplicable | Pendiente | Verificado en la 0.7.83 | APK de ejemplo instalada en Android emulado |
| Web convertida en APK | Pendiente | Pendiente | Pendiente | Pendiente | Pendiente |
| React, Next.js, Flutter | Editar código | Pendiente | Pendiente | Flutter: flujo preparado, sin comprobar | Pendiente |

Los canales de Telegram y WhatsApp se probaron contra servidores simulados: recibir, responder, enviar archivos, borrar mensajes, reconectar y no contestar dos veces. **Ningún bot se ha conectado a una cuenta real.**

La APK optimizada, la que se instala, tiene su propio recorrido en los tres Android: crea una tienda, elige un producto con el dedo, crea un bot, pasa sus pruebas y habla con él en el simulador. Repetir las pruebas antes de publicar descubrió que «Diseñar» cargaba la página dos veces al abrir; corregido.

### Comprobado en la 0.9.128

- Núcleo lógico: 198 de 198
- Android 14 y 16 emulados: 142 de 142, más las del diseño. Android 15: 137 y las del diseño; otras 5 se omitieron porque ese servidor no llegaba a GitHub
- Actualizar encima desde la 0.9.114 y desde la 0.8.99, en Android 15: conserva historial, recordatorio y alarma
- Permisos, componentes, identificador y firma: iguales que en la 0.9.114

Falta verlo en un Samsung, con un modelo real y con cuentas reales de Telegram o WhatsApp.

### Comprobado en la 0.9.134

- Núcleo lógico: 202 de 202
- Android 14 y 16 emulados: 144 de 144, más las del diseño. Android 15: 139 y las del diseño; otras 5 se omitieron porque ese servidor no llegaba a GitHub
- En Android 16, el emulador se apagó a mitad en la primera pasada y se repitió entera; en la segunda, una prueba del Radar que esta versión no toca necesitó un segundo intento
- Construir: plan, permisos, partes y servidor, con un proveedor de IA simulado. **Falta verlo con un modelo real**, que es quien decide la calidad de lo que se construye
- En Termux de verdad, dentro del emulador: las pruebas del bot, el servidor de una página y `/clima` con internet real; un sitio no aprobado se rechaza
- Fotos, audios, botones, encuestas y ubicaciones: contra servidores simulados de los tres canales
- Actualizar encima desde la 0.9.128 y la 0.8.99, en Android 15: conserva historial, recordatorio y alarma
- Permisos de Android, componentes, identificador y firma: iguales que en la 0.9.128

### Comprobado en la 0.9.140

- Núcleo lógico: 203 de 203
- Android 16 y 17 emulados: 145 de 145. Android 14: 139 y Android 15: 140; las demás se omitieron porque necesitan servicios de internet que ese servidor no alcanzaba. Diseño: bien en las cuatro versiones
- La APK optimizada que se entrega, recorrida en las cuatro versiones
- Actualizar encima desde la 0.9.134 y la 0.8.99, en Android 15: conserva historial, recordatorio y alarma
- Permisos, componentes, identificador y firma: iguales que en la 0.9.134
- Falta verlo en el Samsung, con el modelo real

### Comprobado en la 0.9.144

- Núcleo lógico: 207 de 207
- Android 14, 15, 16 y 17 emulados: 146 pruebas sin fallos. En Android 16 se omitió la del bot en Termux, porque el servidor de descargas de Termux estaba a medio actualizar
- Tarea real en Chrome, en las cuatro versiones: espera el inicio de sesión, abre un menú que solo acepta un dedo, comprueba el resultado y se rinde tras tres toques inútiles. Con una página de prueba y una IA simulada
- Actualizar encima desde la 0.9.140 y la 0.8.99, en Android 15: conserva los datos. Permisos y componentes: iguales que en la 0.9.140
- Falta verlo en el Samsung, con el modelo y la página reales

## Lo que no hace todavía

- Convertir una web en APK, editor visual de apps Android y compilar dentro del teléfono
- Publicar páginas en internet. Por ahora se exportan en ZIP
- Instalar la página como aplicación (PWA)
- Cobrar o confirmar pagos
- Simular bots que no se crearon con NEXUS
