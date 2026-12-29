# Hoja de ruta

Estado al 28 de diciembre de 2026.

**Leyenda:** ✅ comprobado en un Android 14 emulado · 🧪 comprobado con pruebas de código · 🟡 implementado, falta probarlo en un teléfono real
o con una clave real · ⬜ pendiente

## Fase 1 · Base

- ✅ Compila en GitHub Actions; APK firmada, optimizada y descargable
- ✅ La APK final abre, responde órdenes y descarga el catálogo real de OpenUncensored
- 🟡 Instalación y actualización en un Samsung

## Fase 2 · Inteligencia artificial

- ✅ OpenUncensored como único proveedor; OpenRouter excluido en cada petición
- ✅ Clave cifrada con Android Keystore
- ✅ Descubrimiento de modelos y elección automática del más económico
- 🧪 Límites diario y mensual, también con consultas simultáneas; registro de consumo y coste
- 🧪 Caché, contexto acotado y compresión de conversaciones
- ✅ Memoria persistente y recuperación de recuerdos relacionados
- 🟡 Respuestas de modelos reales: solo se probó contra un proveedor simulado con el mismo formato
- 🟡 Visión: la imagen se envía en formato OpenAI (`image_url`); la documentación del proveedor no lo detalla

## Fase 3 · Agente visual

- ✅ Lee pantalla, escribe, pulsa, se desplaza y abre aplicaciones
- ✅ Pide permiso antes de acciones sensibles, y no actúa si dices que no
- ✅ Comprueba el resultado en pantalla
- ✅ Panel flotante con DETENER y parada con el botón de volumen
- ✅ Se detiene ante contraseñas sin enviar nada; no abre aplicaciones financieras
- ✅ OCR local con MediaProjection, y toque sobre el texto reconocido
- ✅ Lee páginas web en Chrome
- 🟡 Reconocer imágenes sin texto: depende de un modelo de visión real
- 🟡 Calidad al planificar tareas largas: depende del modelo que elijas

## Fase 4 · Automatización

- ✅ Volumen, linterna, hora, batería, abrir aplicaciones
- ✅ Recordatorios exactos; ✅ rutinas; ✅ lectura de notificaciones ocultando códigos
- ✅ Archivos dentro de carpetas autorizadas
- ✅ Termux real: ejecutar órdenes revisadas y recoger su resultado
- 🟡 Reconocimiento de voz y respuestas habladas: el emulador de GitHub no tiene audio
- 🟡 Recuperar recordatorios tras reiniciar el teléfono

## Fase 5 · Interfaz

- ✅ Asistente, historial, automatizaciones, consumo, ajustes, archivos, terminal, memoria y aplicaciones protegidas
- 🟡 Consumo de batería en uso diario: sin medir

## Siguiente

- ⬜ Prueba en el teléfono real con una clave real, y ajustar el agente con lo que falle
- ⬜ Que NEXUS encadene órdenes de archivos desde la conversación (hoy se manejan en su pantalla)
- ⬜ Dictar desde el botón flotante sin abrir la aplicación
- ⬜ Exportar e importar recuerdos y rutinas
- ⬜ Pruebas en Android 15 y 16
