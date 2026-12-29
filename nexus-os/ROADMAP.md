# Hoja de ruta

Estado al 29 de diciembre de 2026, versión 0.2.

**Leyenda:** ✅ comprobado en Android emulado · 🧪 comprobado con pruebas de código · 🟡 implementado, falta probarlo en un teléfono real o con una
clave real · ⬜ pendiente

## Entrega

- ✅ Firma permanente desde GitHub Secrets, igual en todas las ramas; CI comprueba que la APK lleva esa firma
- ✅ Release con la APK directa, solo si pasan todas las pruebas
- ✅ La base de datos de la versión anterior se conserva al actualizar
- 🟡 Instalación y actualización en un Samsung

## Inteligencia artificial y ahorro

- ✅ OpenUncensored como único proveedor; OpenRouter excluido en cada petición
- ✅ Clave cifrada con Android Keystore; catálogo real descargado desde la APK final
- 🧪 Límite mensual (US$2) y diario (US$0.10) configurables, comprobados antes de gastar
- ✅ Ahorro extremo, activado de fábrica: órdenes locales, tareas claras de varios pasos sin IA, OCR antes que visión, capturas sin repetir, menos
  contexto y siempre el modelo más económico
- ✅ Memoria persistente que aprende datos claros, sustituye los que quedan viejos y avisa
- 🧪 Caché, también para la misma pregunta escrita de otra forma
- 🟡 Respuestas, visión y planificación de modelos reales: hasta ahora se probó contra un proveedor simulado con el mismo formato

## Agente

- ✅ Lee, escribe, pulsa, se desplaza, abre aplicaciones y comprueba el resultado
- ✅ Planifica por etapas y cambia de camino si algo falla; se detiene si nada funciona
- ✅ Pide permiso antes de acciones sensibles, y si dices que no, no actúa
- ✅ Se cancela con DETENER, el botón de bajar volumen, la notificación o «detente»
- ✅ Se detiene ante contraseñas sin enviar nada; no abre aplicaciones financieras
- ✅ La captura se limita a la ventana activa: lo que haya detrás no se lee ni se envía

## Protección contra instrucciones maliciosas

- ✅ Retira de páginas, OCR y documentos los textos que dan órdenes a la IA, y desde ese momento pide permiso para todo
- 🧪 Aunque el modelo esté completamente engañado, no puede enviar, comprar, escribir datos que no dijiste ni abrir direcciones sin tu permiso
- 🟡 Eficacia contra ataques nuevos: el filtro reconoce patrones, no todo lo posible. Ver límites conocidos

## Teléfono

- ✅ Volumen, linterna, batería, notificaciones, rutinas, archivos y Termux
- ✅ Recordatorios exactos, también después de reiniciar el teléfono
- ✅ Notas y lectura de documentos de texto, PDF e imágenes, sin salir del teléfono
- ✅ Copia de seguridad en un archivo, sin la clave
- ✅ Voz de salida: genera audio en español
- 🟡 Dictado: el panel abre el micrófono; falta comprobar que entiende tu voz

## Interfaz y diagnóstico

- ✅ Panel flotante con etapas, versión reducida y animaciones; historial de tareas con duración, tokens, coste y batería
- ✅ Diagnóstico interno con 16 pruebas; lo que no se puede ejecutar sale como «sin probar»
- 🟡 Consumo de batería: NEXUS lo mide, pero falta una medición en uso diario

## Siguiente

- ⬜ Pasar el diagnóstico en el Samsung con una clave real y ajustar lo que falle
- ⬜ Pantalla dividida: implementada con el mismo recorte, falta probarla
- ⬜ Documentos de Word
