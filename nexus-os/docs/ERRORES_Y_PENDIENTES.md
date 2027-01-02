# Errores y pendientes

## Corregidos durante el desarrollo

| Error | Cómo se detectó | Solución |
|---|---|---|
| La app se cerraba si Android desconectaba el servicio de pantalla al mostrar el panel flotante | Android 16 emulado | No se muestra y sigue; una confirmación que no se puede enseñar cuenta como «no» |
| El núcleo pequeño cerraba el emulador de Android 15 y 16 al cambiar de estado | Android emulado, registro en vivo | Se dibuja en memoria y no con la GPU; 60 cambios seguidos sin fallos |
| El Radar borraba el aviso de una fuente caída y movía la hora de la última actualización correcta | Android emulado | El fallo se conserva y solo cuentan las respuestas de verdad |
| El teclado tapaba Guardar y Cancelar al crear una rutina | Revisión de capturas | Se abre sin teclado |
| El agente de CODE podía quedarse esperando si pedía dos permisos seguidos | Android emulado | La pregunta se retira antes de contestarla |
| CODE se quedaba con «analiza este repositorio», que es una orden del Radar | Android emulado | Lo que dice «este repositorio» o «me conviene» vuelve al Radar |
| «Los mejores proyectos de hoy» salía vacío de madrugada | Android emulado, pasada la medianoche | «Hoy» incluye las últimas seis horas |
| CODE no abría la sección pedida por voz o desde el Radar | Android emulado | La orden se atiende fuera del efecto que la vaciaba |
| Instalar un paquete en Termux podía esperar para siempre una respuesta invisible | Termux auténtico | Se instala sin preguntas y conservando la configuración |
| Con Termux pero sin Node, las pruebas de JavaScript fallaban | Android emulado | Corren en el teléfono |
| Una página de la vista previa podía salir a internet por WebSocket | Revisión de seguridad | Política de contenido en cada respuesta; WebRTC retirado de la página |
| Una propuesta para NEXUS podía cambiar los flujos que firman y publican | Revisión de seguridad | Se bloquea al publicar |
| Cancelar una consulta tardaba 20 s en cortar la red | Prueba de código | La cancelación vuelve al instante y la conexión se cierra aparte |
| La compilación fallaba a veces por el esquema de la base de datos | GitHub Actions | Complemento oficial de Room y esquema guardado en el repositorio |
| Quitar el acceso a una carpeta daba error | Android emulado | Se libera el permiso del árbol, no el del documento |
| Un número de tarjeta escrito en el chat quedaba en el historial | Revisión de capturas | Los secretos se ocultan antes de guardar y de enviar |
| El botón flotante tapaba la propia aplicación | Revisión de capturas | Se oculta mientras NEXUS está a la vista |
| El agente podía decidir sobre una copia antigua de la pantalla | Android emulado | Se vacía la caché de accesibilidad antes de cada lectura |
| La captura incluía lo que se veía detrás de un aviso, incluso una contraseña | Android emulado | Se recorta a la ventana activa antes de leer o enviar |
| «Escribe hola y envíalo» se tomaba como texto literal al resolverlo sin IA | Android emulado | Si detrás de la «y» hay otra orden, decide la IA |
| «Compartir informe» podía cerrar la aplicación | Android emulado | El texto con «%» ya no se interpreta como formato |
| El script de firma podía sobrescribir una firma si GitHub no respondía, y su respaldo no iba cifrado | Revisión pedida por el usuario | Se detiene ante la duda; respaldo cifrado; 18 pruebas |
| Una habilidad se paraba porque Chrome abría en otra página | Android emulado | Si el campo donde se escribe ya está a la vista, se salta el toque previo |
| Los toques guiados por OCR caían algo más arriba de lo debido | Android emulado | La captura usa el tamaño real de la pantalla y se ajusta al girar |
| Algunas capturas se quedaban sin imagen | Android emulado | Se vacían los fotogramas atrasados antes de pedir uno nuevo |
| Un toque no comunicado se tomaba como parte del paso anterior | Android emulado | Se avisa durante la demostración y al revisarla |
| El agente pedía permiso hasta para navegar por los ajustes | Android emulado | Solo pregunta en botones e interruptores |
| Un proyecto de 31 horas mostraba «7 días: +64» sin tener mediciones | Lo vio el usuario en su Samsung | Cada periodo exige una medición propia; lo ganado desde la creación va aparte |
| «0 APK nuevas» con más de mil proyectos | Lo vio el usuario | Solo contaban las de proyectos seguidos. Ahora se revisan más publicaciones y se separan las nuevas de las ya publicadas |
| Si GitHub no respondía, el radar se daba por desconectado y no preguntaba a las demás fuentes | Android emulado | Un servicio caído ya no detiene al resto |
| «Encuentra modelos para celulares con 8 GB» no respondía nada: buscaba también la palabra «encuentra» | Android emulado | Se ignoran los verbos de la orden, y si lo guardado no basta se consulta Hugging Face |
| Un tokenizador suelto hacía que un modelo pareciera caber | Modelos reales de Hugging Face | Si no se sabe cuánto mide el modelo entero, el semáforo no pasa de amarillo |
| Uno de cada cuatro repositorios nuevos salía como «vacío» | 1.466 proyectos reales | GitHub calcula el tamaño con días de retraso: ahora se exige además que nadie haya subido nada |
| Si una tarea de Agents, CODE o investigación terminaba muy rápido, la aplicación podía cerrarse | Android emulado | El aviso fijo ya no se retira antes de mostrarse. Un cierre durante las pruebas cuenta siempre como fallo |
| «El más barato» elegía modelos antiguos o flojos | Lo vio el usuario en una fórmula | Se exige una puntuación mínima, publicada por el proveedor |
| Con letra grande, los avisos de Agents quedaban fuera de la vista y «Consumo» se cortaba en la barra | Android emulado | La pantalla sube sola y los nombres se ajustan. Más en [NEXUS_AGENTS.md](NEXUS_AGENTS.md) |

## Lo que Android no deja observar al aprender

- **Toques que la aplicación no comunica.** Android solo informa si la aplicación avisa. No lo hacen los juegos, lo que se dibuja a mano y algunas
  pantallas que cambian en el mismo instante del toque. NEXUS lo nota a menudo y te lo dice; usa **SEÑALAR** y ese toque lo recibe NEXUS, que lo aprende
  y lo hace por ti. Si el elemento no tiene ni texto ni identificador, al repetirlo se pide permiso, porque solo queda su posición.
- **La tecla Intro del teclado.** Se deduce de lo que pasa después. Al revisar, comprueba «Pulsar Intro después».
- **El gesto de volver atrás.** Se deduce cuando reaparece la pantalla anterior. Dentro de una misma pantalla no se nota.
- **Pulsación larga, arrastrar, pellizcar y dibujar:** no se aprenden.
- **Contraseñas, códigos, huella, avisos de permisos del sistema y pantallas bancarias:** no se registran nunca. Ese tramo lo haces tú.
- **Mensajería, correo, teléfono y contactos:** no se pueden enseñar, para no registrar conversaciones.
- **Páginas web:** el navegador informa de los toques en enlaces y botones, pero una página puede tener controles sin nombre.
- **Aplicaciones con protección de captura:** el OCR no puede ayudar ahí.
- **Resultados de una búsqueda:** se aprende «el primero de la lista», no ese producto. Cámbialo al revisar si querías ese en concreto.
- **Una aplicación actualizada a fondo** puede necesitar que le enseñes el paso otra vez.

## Límites del radar

- **Ningún modo es instantáneo.** Android no ejecuta trabajo periódico con menos de 15 minutos, y Samsung lo retrasa más si la batería de NEXUS está restringida.
- **La cuota sin cuenta va por dirección de internet.** Con datos móviles compartes dirección con otros clientes de tu operador, y ellos pueden agotar las 60
  consultas por hora. Afecta a seguimientos, versiones y fichas. Un permiso de solo lectura lo evita.
- GitHub devuelve 100 resultados por página y el radar lee dos como mucho. Con temas muy amplios puede perder alguno.
- Hugging Face, GitLab y Codeberg se consultan por turnos, con temas fijos. Las palabras de tus radares se aplican a lo que devuelven, no a la consulta.
- Sin cuenta de GitHub se revisan unas 8 publicaciones por búsqueda automática y 16 a mano. Una APK puede tardar varias búsquedas en aparecer.
- La memoria que pide un modelo es una estimación hecha con el caso más caro de su tamaño. Un modelo en amarillo puede funcionar; uno en verde puede ir lento.
- El certificado de una APK se lee, pero no se comprueba que el archivo entero coincida con él: habría que descargarlo.
- Product Hunt se lee por su canal público (RSS). Su API exige una cuenta y una clave propias: está preparada como «pendiente de configuración», sin usar.
- «Documentación publicada» solo detecta cambios en la wiki: GitHub no informa de otros.
- La primera vez, F-Droid solo anota la fecha. Desde la segunda consulta trae lo que cambia.
- La traducción es de Google y se hace en el teléfono; a veces es literal.
- Los riesgos salen de lo que está escrito y del manifiesto. No se examina el código de ninguna APK.
- Los avisos push necesitan un servidor y tu autorización: [RADAR_PUSH.md](RADAR_PUSH.md).

## Límites conocidos

- **Agent Core:** necesita Termux de F-Droid, cerca de 1 GB y unos 300 a 600 MB de memoria encendido. `proot` separa, pero no es una caja fuerte. Detalle en [NEXUS_AGENT_CORE.md](NEXUS_AGENT_CORE.md).
- **Puntuaciones de modelos:** son las que publica OpenUncensored y cambian. NEXUS no mide la calidad por su cuenta.
- **Carpeta autorizada que no responde:** a veces Android tarda un instante en contestar y NEXUS creía que no había permiso. Desde la 0.9.144 espera y, si sigue igual, lo dice con ese nombre.
- **Tareas en páginas web:** NEXUS repite como mucho tres veces el mismo toque si no aparece lo esperado. Ante una contraseña, un código o una tarjeta se para, no lee ni envía esa pantalla, y sigue cuando tocas SEGUIR. Los «no soy un robot» los resuelves tú.
- **Habilidades importadas:** la suma de control detecta archivos dañados, no quién los hizo. Por eso se validan y las apruebas tú, paso a paso.
- **Habilidades y horario:** no se lanzan solas a una hora; necesitan que estés delante.
- **Informes:** NEXUS comprueba citas y cifras, no la interpretación. Un informe puede estar bien citado y aun así equivocarse; revisa lo importante
  en las fuentes.
- **Buscadores:** pueden pedir verificar que eres una persona. NEXUS no intenta saltárselo: usa el siguiente o se queda con Wikipedia.
- **Páginas de pago o con sesión** no se leen: el lector no usa tus cuentas. Los PDF de internet tampoco, por ahora.
- **La copia de seguridad** todavía no incluye los informes; guárdalos en PDF.
- **Modelos reales:** las pruebas automáticas usan un proveedor simulado. En el teléfono del dueño ya respondió uno real y mostró un fallo (`tap(13)`), corregido en la 0.9.140. Tras actualizar, repite *Ajustes → Diagnóstico → Agente con IA*.
- **«Comprobado en pantalla»** significa que se ve el texto esperado. No garantiza que la otra aplicación terminara bien, por ejemplo que un mensaje se
  entregara.
- **Instrucciones maliciosas:** ningún filtro las reconoce todas. Por eso las acciones sensibles piden permiso siempre; lee lo que apruebas.
- **El modelo de visión** puede recibir una imagen con un texto engañoso que el OCR no leyó. Sus acciones pasan por los mismos permisos.
- **Ocultar secretos** funciona por patrones: no escribas contraseñas en el chat.
- **Aplicaciones protegidas:** los bancos se reconocen por nombre. Si usas uno que no aparece marcado, añádelo en *Ajustes → Aplicaciones protegidas*.
- **El modelo más económico** puede planificar peor. Si las tareas fallan mucho, apaga el ahorro extremo y elige otro modelo.
- **Batería:** Android solo informa el consumo de todo el teléfono, no el de cada aplicación.
- **Rutinas:** Android puede retrasarlas para ahorrar batería. Los recordatorios sí son puntuales.
- **Aplicaciones con protección de captura** salen en negro. Es una decisión de Android y se respeta.
- **La copia de seguridad** no va cifrada.

## Dónde ver los errores

En la aplicación: *Historial → Actividad y errores*. Guarda 30 días, incluye el último cierre inesperado y no sale del teléfono.
