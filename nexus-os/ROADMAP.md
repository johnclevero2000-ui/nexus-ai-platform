# Hoja de ruta

Estado al 2 de enero de 2027: versión 0.9.158, «de prueba». Añade NEXUS AGENT CORE. La 0.9.144 corrige las tareas dentro de páginas web: entiende direcciones sin `https://`, toca como un dedo, no insiste en una página que cambia sola y espera a que inicies sesión. La anterior, 0.9.140, corrigió `tap(13)`, el aviso de Termux y el panel que tapaba botones. Las dos, la 0.9.134 y la 0.9.128 figuran «de prueba» en GitHub hasta que el dueño marque una como definitiva.

**Leyenda:** ✅ comprobado en Android emulado · 🧪 comprobado con pruebas de código · 🟡 implementado, falta probarlo en un teléfono real o con una
clave real · ⬜ pendiente

## NEXUS AGENT CORE

El motor original Hermes Agent 1.1.3 dentro de Termux, con permisos, presupuesto, memoria, habilidades, especialistas, terminal y herramientas propias. Estado, pruebas y límites en [docs/NEXUS_AGENT_CORE.md](docs/NEXUS_AGENT_CORE.md). 🟡 Falta probarlo en un Samsung real con un modelo real.

## Diseño rojo y negro

Hecho y probado en Android 14, 15 y 16 emulados; falta verlo en un Samsung real. Detalle en [docs/DISENO_ROJO.md](docs/DISENO_ROJO.md).

## NEXUS AGENTS

- Qué funciona, qué se probó y qué falta: [docs/NEXUS_AGENTS.md](docs/NEXUS_AGENTS.md)

## NEXUS Studio

Páginas web con editor visual táctil, ayuda de IA por partes y creador de bots con simulador. Tabla de lo comprobado y de lo que falta en [docs/NEXUS_STUDIO.md](docs/NEXUS_STUDIO.md). Pendiente: convertir una web en APK, compilar en el teléfono, PWA y publicar páginas.

## NEXUS CODE

- Estado, límites y pendientes en [docs/ROADMAP_CODE.md](docs/ROADMAP_CODE.md); pruebas en [docs/PRUEBAS_CODE.md](docs/PRUEBAS_CODE.md)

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

## Radar de proyectos

Detalle de lo comprobado en docs/INFORME_RADAR.md.

- ✅ Encuentra proyectos recién creados en GitHub, sin cuenta ni IA. Probado contra el servicio real
- ✅ Hugging Face, F-Droid, GitLab, Hacker News y RSS, también con sus servicios reales
- 🟡 Codeberg: implementado; limitó el servidor de pruebas y no llegó a responder con datos
- ✅ Cinco radares de fábrica y los que crees, por pantalla o hablando
- ✅ Sigue a desarrolladores y proyectos: repositorios, versiones, preliminares y APK. Probado con un GitHub simulado
- ✅ Crecimiento medido en el teléfono; si faltan datos, lo dice
- ✅ Avisos con botones, tope por hora, horario silencioso y grupo; sin repetir y sin avalancha la primera vez
- ✅ Puntuación explicada, separada de la revisión de riesgos
- ✅ Ficha sin IA y análisis con coste previo, presupuesto propio de US$0.20 y reutilización por commit. IA simulada
- ✅ Mejoras para NEXUS, con propuesta e instrucción para Claude
- ✅ Aprende de tus marcas solo si lo autorizas, y se puede borrar
- ✅ Órdenes en lenguaje natural como herramientas del asistente
- ✅ Trabajo periódico con la pantalla apagada; sigue programado tras reiniciar
- ✅ Traducción gratuita dentro del teléfono, activada de fábrica; funciona sin conexión tras descargar el idioma
- 🧪 Resúmenes por plantilla y su programación; la redacción con IA está sin probar
- 🟡 Consumo de batería en tu Samsung: un emulador no lo mide
- 🟡 Permiso opcional de GitHub: implementado, sin probar con uno real
- ⬜ Avisos push: diseñados en docs/RADAR_PUSH.md, sin servidor ni Firebase
- ✅ Product Hunt por su canal público (RSS). Su API exige cuenta y clave propias: sin usar

### Radar 2.0

- ✅ Emergentes: lo creado en los últimos minutos, horas o días, también con cero estrellas, y cuánto tardó NEXUS en verlo
- ✅ Tendencias solo con mediciones propias, con gráfico; lo ganado desde la creación se muestra aparte
- ✅ Modelos IA de Hugging Face, con su origen, tamaño real y si caben en tu teléfono. No descarga ninguno
- ✅ APK: lee manifiesto y certificado descargando unos 100 KB, sin bajar ni instalar la aplicación
- ✅ Para ti: diez recomendaciones por categoría, con ocho puntuaciones independientes y su explicación
- ✅ Comparador de dos a cinco proyectos con «¿Cuál me conviene?», sin IA
- 🟡 Comparación redactada por IA: solo probada con un proveedor simulado
- ✅ NEXUS LAB: qué proyectos mejorarían esta aplicación, con instrucción para Claude Code
- ✅ Temas críticos, avisos por tipo y botones Abrir, Analizar y Silenciar
- ✅ Buscador único con palabras normales, en lo guardado y en internet
- ✅ Perfil de intereses visible, que se puede exportar y borrar
- 🧪 Rendimiento con 10.000 proyectos guardados: también medido en Android emulado
- 🟡 Compatibilidad calculada para tu Samsung de 8 GB: el cálculo está probado, pero ningún modelo se ha ejecutado en él
- ⬜ Ejecutar modelos dentro de NEXUS: fuera de este encargo

## Aprender por demostración

- ✅ ENSEÑAR observa solo las aplicaciones autorizadas, con indicador fijo, aviso y FINALIZAR siempre a la vista
- ✅ Convierte la demostración en pasos editables con variables, condiciones, resultados esperados, límites y qué hacer si algo falla
- ✅ Nada se guarda sin tu aprobación; cada cambio crea una versión y las anteriores se restauran
- ✅ Repite sin IA y con 0 tokens, señalando cada objetivo antes de tocarlo y comprobando el resultado
- ✅ Se adapta si un botón cambia de texto o de sitio; si desaparece, se detiene y pregunta
- ✅ PAUSAR o «Enseñar el paso» para corregirla; la corrección queda propuesta, no aplicada
- ✅ No registra contraseñas, códigos, tarjetas ni otras aplicaciones; mensajería y correo no se pueden enseñar
- ✅ SEÑALAR para las aplicaciones que no informan de sus toques, con OCR local al repetir
- ✅ Mis habilidades: guardar, versiones, historial, tokens, límites por día, ejecutar por su nombre, exportar e importar con validación
- 🟡 Crear a mano, duplicar, categorías y editar cada paso desde la pantalla: implementado, sin prueba automática
- 🟡 «Preguntar a la IA» por un elemento que cambió: una sola consulta, solo si la pides, y confirmas su respuesta. Sin probar
- 🟡 Ejecutarlas dictando: el reconocimiento de tu voz solo se puede probar en tu teléfono
- 🟡 Aplicaciones reales de tu Samsung: cada una informa de sus toques a su manera
- ⬜ Grabar gestos con dos dedos, arrastrar y pulsación larga

## Investigar en internet

- ✅ Busca en DuckDuckGo, Bing o Wikipedia y lee las páginas en el teléfono, sin gastar
- ✅ Informe sin clave: recopilación de fragmentos breves con sus fuentes. Probado con páginas reales
- ✅ Informe con IA: planifica búsquedas, envía solo lo relevante y redacta con citas. Probado con un proveedor simulado
- 🟡 Calidad de la redacción con un modelo real
- ✅ Comprueba en el teléfono que las citas existan y que las cifras estén en la fuente citada; marca con ⚠ lo que no cuadra
- ✅ Retira de las páginas los textos que dan órdenes a la IA
- ✅ Informes guardados, PDF para compartir o guardar, y lectura en voz alta
- ⬜ Leer PDF encontrados en internet y mostrar gráficos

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
- ✅ Diagnóstico interno con 18 pruebas; lo que no se puede ejecutar sale como «sin probar»
- 🟡 Consumo de batería: NEXUS lo mide, pero falta una medición en uso diario

## Siguiente

- ⬜ Pasar el diagnóstico en el Samsung con una clave real y ajustar lo que falle
- ⬜ Pantalla dividida: implementada con el mismo recorte, falta probarla
- ⬜ Documentos de Word
