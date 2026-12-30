package com.nexus.os.core.radar

/** Un área en la que NEXUS puede mejorar. [part]: qué pieza de la aplicación cambiaría. [problem]: qué falla o falta hoy, según el código real. */
data class LabArea(val key: String, val label: String, val part: String, val problem: String, val benefit: String, internal val words: Regex)

/** NEXUS LAB: qué proyectos pueden mejorar esta aplicación, y en qué. Sin IA. */
object Lab {
    private fun a(key: String, label: String, part: String, problem: String, benefit: String, words: String) = LabArea(key, label, part, problem, benefit, Regex("(?<![a-z0-9])(?:$words)(?![a-z0-9])"))
    /** De lo más concreto a lo más general: la primera que coincide es la principal. */
    val AREAS = listOf(
        a("DEMO", "Aprendizaje por demostración", "Habilidades aprendidas (DemoRecorder, SkillRunner)", "Las habilidades se rompen si la aplicación cambia mucho de aspecto", "Rutinas enseñadas que aguantan más cambios", "programming by demonstration|learning from demonstration|record and replay|imitation learning|teach by showing"),
        a("AGENT", "Agentes visuales", "Agente y control de pantalla (AgentRunner, NexusAccessibilityService)", "Las tareas largas necesitan muchas consultas al modelo", "Tareas de varios pasos más fiables", "gui agent|computer use|phone agent|android agent|mobile agent|phone automation|browser use|computer using agent"),
        a("DECISION", "Motores de decisiones locales", "Planificador local (LocalPlanner)", "El planificador local solo entiende órdenes con forma conocida", "Más tareas resueltas sin gastar en la IA", "rule engine|decision engine|local rules|state machine|function calling model|intent (?:detection|classification|recognition)|on device agent"),
        a("CURSOR", "Cursor inteligente", "Puntero y localización (PointerOverlay, Locator)", "Si una aplicación no describe sus botones, hay que pedir ayuda a un modelo de visión", "Pulsar con precisión sin etiquetas de accesibilidad", "ui grounding|gui grounding|visual grounding|element (?:detection|localization)|click model|omniparser|cursor"),
        a("CAPTURE", "Interpretación de capturas", "Lectura de pantalla (PageReader, ScreenSerializer)", "Entender una captura compleja exige un modelo de visión de pago", "Menos capturas enviadas fuera del teléfono", "screen understanding|screenshot(?:s)?|vision language|vlm|image understanding|screen parsing"),
        a("OCR", "OCR local", "Lectura de texto en imágenes (Ocr)", "El lector actual solo reconoce alfabeto latino", "Leer mejor pantallas, fotos y documentos sin internet", "ocr|text recognition|document parsing|paddleocr|tesseract"),
        a("TOUCH", "Control táctil", "Gestos (NexusAccessibilityService)", "Los gestos se limitan a pulsar, desplazar y escribir", "Gestos más variados y precisos", "accessibility service|touch (?:control|injection)|gesture|scrcpy|shizuku|uiautomator|input injection"),
        a("ASR", "Reconocimiento de voz", "Dictado (Listener)", "Depende del reconocedor que traiga el teléfono", "Dictado propio, también sin internet", "speech recognition|speech to text|asr|whisper|dictation|stt|transcription"),
        a("TTS", "Síntesis de voz", "Voz de salida (Speaker)", "Usa la voz del sistema, que suena mecánica", "Una voz más natural sin internet", "text to speech|tts|speech synthesis|voice cloning|kokoro|piper"),
        a("MEMORY", "Memoria inteligente", "Memoria (MemoryRanker, MemoryExtractor)", "Busca recuerdos por palabras, no por significado", "Recordar lo pertinente aunque se diga de otra forma", "agent memory|ai memory|semantic memory|long term memory|memory layer|vector (?:search|store|db|database)|embeddings?"),
        a("TOKENS", "Reducción del consumo de tokens", "Ahorro de tokens (ContextBuilder, Compressor, caché)", "El historial y las pantallas largas encarecen cada consulta", "Menos gasto por conversación y por tarea", "token (?:optimization|saving|reduction|usage|compression|efficient)|context compression|prompt compression|prompt cach\\w+|fewer tokens|save tokens|reduce tokens"),
        a("MCP", "Herramientas MCP", "Herramientas del asistente (hoy no hay cliente MCP: sería una pieza nueva)", "NEXUS solo usa herramientas escritas dentro de la aplicación", "Conectar servicios sin programar cada uno", "mcp|model context protocol"),
        a("TERMUX", "Control de Termux", "Terminal (Termux, CommandReviewer)", "Cada orden de terminal se propone y se revisa por separado", "Encadenar trabajos en Termux con seguridad", "termux|proot|android terminal"),
        a("LOCAL", "Modelos locales", "Modelos en el teléfono (hoy no existe: sería una pieza nueva)", "Sin internet, NEXUS no puede conversar", "Respuestas sin conexión ni coste, dentro de lo que permita la memoria", "gguf|llama cpp|litert|on device (?:ai|llm|inference|model)|local llm|small language model|offline (?:llm|ai)|mediapipe|mnn|executorch"),
        a("WEB", "Navegación web", "Investigación web (ResearchEngine, WebReader)", "Algunas páginas bloquean la lectura automática", "Informes con más fuentes y mejor leídas", "deep research|web research|web scrap\\w+|crawler|browser agent|browser automation|web agent|readability"),
        a("BATTERY", "Optimización de batería", "Trabajo en segundo plano (RadarWork, PowerMeter)", "El consumo real en tu Samsung todavía no se ha medido", "Menos batería por cada búsqueda", "battery (?:saver|optimization|usage|monitor|life|drain)|power consumption|doze|wakelock"),
        a("AUTO", "Automatización de tareas", "Rutinas (Routines, SkillRunner)", "Las rutinas se activan por hora o por ti, no por lo que ocurre", "Automatizaciones que reaccionan a más cosas", "android automation|tasker|macros?|workflow automation|macrodroid|routines?|automation app"),
    )
    /** Un juego o una web pueden mencionar «cursor» o «macro»: hace falta que tengan que ver con IA, Android o desarrollo. */
    private val CONTEXT = setOf(Category.AI, Category.AGENT, Category.MODEL, Category.ANDROID, Category.VISION, Category.VOICE, Category.TERMINAL, Category.AUTOMATION)

    fun areas(p: Project): List<LabArea> = if (Classifier.of(p).none { it in CONTEXT }) emptyList() else AREAS.filter { it.words.containsMatchIn(p.text) }
    fun area(key: String) = AREAS.firstOrNull { it.key == key }
}
