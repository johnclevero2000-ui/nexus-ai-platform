# NEXUS Studio

Crear páginas web y bots desde el teléfono, dentro de **Code**. Las plantillas, el editor visual y el simulador no gastan saldo ni necesitan internet. La IA es opcional y siempre enseña antes su coste máximo.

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

Funciones: catálogo, respuestas fijas, horario, recordatorios, notas, archivos, bienvenida y moderación de grupos, y respuestas con IA. Las que un canal no admite salen apagadas con el motivo.

1. **Simular** habla con el bot en el teléfono, sin cuenta ni internet. Repite la conversación con el código de ese momento, así que al cambiarlo ves el efecto.
2. **Probar** ejecuta sus pruebas.
3. **Configurar** cambia funciones y textos. Lo que editaste tú o la IA se respeta y se enumera.
4. **Programar algo nuevo** se lo pide al agente. Esto sí gasta. Si pusiste un ejemplo, se convierte en una prueba que tiene que pasar.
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

## Lo que no hace todavía

- Convertir una web en APK, editor visual de apps Android y compilar dentro del teléfono
- Publicar páginas en internet. Por ahora se exportan en ZIP
- Instalar la página como aplicación (PWA)
- Cobrar o confirmar pagos
- Simular bots que no se crearon con NEXUS
