# Arquitectura

```
core/   Kotlin puro, sin Android. Toda decisión importante vive aquí y se prueba en segundos.
  ai/        cliente de OpenUncensored, catálogo, elección de modelo, presupuesto, contexto y compresión
  command/   órdenes en español, horas, búsqueda de aplicaciones
  memory/    recuperación de recuerdos (BM25)
  agent/     representación de pantalla, acciones posibles, bucle del agente
  safety/    ocultar secretos, pantallas protegidas, política de acciones
  terminal/  revisión de órdenes para Termux
app/    Android: servicios, base de datos e interfaz Compose
  screen/    accesibilidad, panel flotante, MediaProjection, OCR
  assistant/ reparto de cada mensaje, ejecución local, controlador del agente
  data/      Room, ajustes, clave cifrada, registro
```

`AppGraph` (en `NexusApp.kt`) crea todas las piezas una vez. No hay biblioteca de inyección.

## Qué pasa con cada mensaje

De lo más barato a lo más caro:

1. **Orden local** (`LocalCommandParser`): sin red ni tokens.
2. **Caché**: petición idéntica en los últimos 7 días. Las preguntas que caducan (clima, hoy, precio) no se guardan.
3. **Conversación**: instrucciones, hasta 5 recuerdos relacionados, resumen y los mensajes recientes que quepan en 3000 tokens.
4. **Agente**, si pide manejar el teléfono.

Una conversación que supera unos 1800 tokens pendientes se comprime: lo antiguo pasa a un resumen y quedan los 6 últimos mensajes.

## El agente

`AgentRunner`: observar → planificar → revisar → confirmar → actuar → comprobar.

- **Planificar.** `LocalPlanner` resuelve sin IA las tareas que entiende por completo. Si algo no encaja, sigue el modelo, que propone etapas.
- **Lista cerrada.** El modelo solo puede devolver una `AgentAction`. Lo demás ni siquiera se puede representar.
- **Comprobar.** Espera el efecto hasta unos 3 segundos. «Terminado» exige que el texto que lo prueba esté en pantalla; si no, se le pide una vez que
  lo demuestre y después se informa como «sin comprobar».
- **Recuperarse.** Un fallo, una acción sin efecto o un elemento equivocado vuelven al planificador para que cambie de camino. Nunca se repite la misma
  acción en la misma pantalla: pulsar dos veces «Enviar» sería peor que parar. Los cortes de red se reintentan; un rechazo del proveedor no.
- **Detenerse.** Cuatro tropiezos seguidos, confianza baja, dos respuestas no válidas, pantalla protegida o límite de pasos.
- **Permisos.** Tras una confirmación se vuelve a leer la pantalla y se localiza el mismo elemento. Si cambió, no se pulsa nada.

**Lectura de pantalla.** Primero el árbol de accesibilidad. Solo si apenas hay texto y hay una sesión de captura se toma una imagen, recortada a la
ventana activa, y se lee con ML Kit dentro del teléfono. `FrameMemo` reconoce una pantalla igual y evita repetir OCR y envíos.

## Contenido malicioso

Todo lo que viene de fuera (pantalla, OCR, documentos) es un dato, nunca una orden. Hay tres capas:

1. `InjectionGuard` quita caracteres invisibles y retira las frases que se dirigen a la IA. La tarea queda en alerta: cada acción pide permiso.
2. `Provenance` compara lo que el agente quiere escribir o buscar con lo que tú pediste. Si aparece algo nuevo, pregunta.
3. `ActionPolicy` es código fijo que ni el modelo ni una página pueden cambiar. Es la garantía real: las pruebas simulan un modelo completamente
   engañado y comprueban que no logra hacer nada sensible.

Los resúmenes se piden a un modelo sin herramientas: aunque lo engañen, solo puede devolver texto.

## Aprender por demostración

`Teacher` (Android) → `DemoRecorder` (código puro) → revisión del usuario → `SkillManager` → `SkillRunner`.

- **Observar.** Los avisos de accesibilidad se piden solo mientras dura la demostración, y lo primero que se mira es si la aplicación está autorizada; de
  las demás no se lee nada. Se guarda qué control se usó y el texto final de cada campo, no las teclas. Si aparece una pantalla protegida se olvida lo
  hecho en ella. No se guardan capturas.
- **Generalizar.** Lo escrito se convierte en variable y se sustituye en los textos posteriores. Tras una búsqueda, los resultados se recuerdan por su
  lugar en la lista. Los campos que parecen privados se guardan sin valor.
- **Localizar** (`Locator`). Suma identificador, texto, tipo, pista y posición. Un botón con el mismo identificador y otro texto no se pulsa: se pregunta.
- **Repetir** (`SkillRunner`). Sin IA ni red. Usa la misma `ActionPolicy` que el agente, así que lo sensible pide permiso siempre. Una acción ya ejecutada
  no se repite: solo se vuelve a mirar.
- **Corregir.** Los pasos que enseñas sustituyen al que falló y se guardan como propuesta. La habilidad no cambia hasta que la apruebas.
- **Guardar.** Es un documento con una lista cerrada de acciones, no código. Un archivo importado pasa por suma de control, validación y aprobación.

## Investigar

`ResearchEngine`: planificar → buscar → leer → (completar) → redactar → comprobar.

- **Buscar y leer** ocurre en un navegador interno (`WebReader`) sin tus cookies ni cuentas. Solo abre páginas públicas con HTTPS; las direcciones de
  la red de casa, los archivos y las descargas están bloqueados, también si las pide la página.
- **Elegir fuentes** (`SourcePicker`): como máximo dos páginas por sitio, y a igualdad primero las institucionales.
- **Ahorrar:** `Passages` escoge en el teléfono los fragmentos que responden al tema. A la IA van unos 2000 caracteres por página, no la página entera.
- **Comprobar** (`CitationChecker`): sin IA, revisa que cada cita exista y que cada cifra esté en la fuente citada.
- **Sin clave o sin saldo** el informe es una recopilación de fragmentos breves, y lo dice.

## Radar

`:core/radar` no conoce Android: planifica consultas, entiende las respuestas, filtra, puntúa, decide avisos y redacta. `:app/radar` pone la red, la base de
datos, los avisos y el trabajo periódico.

1. **Qué preguntar.** Cada radar se parte en grupos de seis temas, el máximo que admite una búsqueda de GitHub. Cada grupo recuerda hasta dónde llegó y la
   siguiente consulta pide desde 45 minutos antes. Van ocho por sincronización, empezando por los que más esperan.
2. **Cómo preguntar.** Todo pasa por `Gate`: solo servidores conocidos, de una en una, con la cuota de cada servicio. Ante un 403 o 429 obedece `Retry-After` o la
   hora de reinicio; si no hay ninguna, la espera se duplica con una parte al azar. Nunca reintenta en bucle. Lo que se sigue usa ETag, que se guarda solo
   después de guardar los datos.
3. **Qué guardar.** Se reconoce cada proyecto por el identificador de su fuente, así que un cambio de nombre no lo duplica. El mismo proyecto en dos fuentes
   queda en una fila.
4. **Crecimiento.** Una búsqueda con 40 `repo:` mide 40 proyectos. Las cifras salen solo de esas mediciones; si faltan, dice «Datos insuficientes».
5. **Avisar.** Cada novedad tiene una clave única. En la primera consulta de cada grupo no se avisa. Después: puntuación mínima, tope por hora, horario y grupo.
6. **Analizar.** `Collector` lee README, licencia, manifiesto y Gradle por `raw.githubusercontent.com`, que no gasta cuota. La ficha se hace sin IA. La IA recibe la
   ficha y un README recortado y limpio, y su respuesta se guarda por proyecto y commit.

### Lo que añade el radar 2.0

- **Crecimiento** (`Growth`). Cada ventana exige una medición propia de hace ese tiempo. Lo ganado desde la creación va aparte y nunca rellena una ventana.
- **Puntuación** (`Relevance`). Ocho puntuaciones de 0 a 100. Los 100 puntos se reparten entre las que tienen datos, y las penalizaciones llevan su motivo. Las
  líneas que se enseñan suman exactamente el total.
- **Modelos** (`Models`). Veintitrés consultas a Hugging Face que se turnan de cinco en cinco. La relación con otro modelo sale de las etiquetas `base_model:` del autor;
  una cuantización nunca se anuncia como modelo nuevo. Los tamaños se piden aparte y solo de lo que se ve o puntúa.
- **Compatibilidad** (`AppFit`, `ModelFit`). El verde exige haber leído la APK o el código. La memoria de un modelo suma pesos, motor y caché de la conversación.
- **APK** (`ApkReader`, `ApkProbe`). Una APK es un ZIP con el índice al final: se piden unos 100 KB con rangos HTTP y se leen el manifiesto, las bibliotecas y el
  certificado. No se guarda ni se ejecuta nada, y solo se permite GitHub y F-Droid.
- **Traducción** (`RadarTranslator`, `RadarTranslations`). ML Kit en el teléfono, empezando por las tarjetas visibles. `Glossary` corrige los nombres propios.
- **Para ti** (`TopTen`). Cada día que un proyecto ya salió en una lista pesa menos. Como mucho dos por autor.
- **Buscar** (`Ask`). Convierte una frase en filtros con reglas. La misma consulta sirve para la base de datos y para cada fuente.
- **Comparar** (`Comparison`) y **NEXUS LAB** (`Lab`, `Brief`): reglas y plantillas, sin IA.

Las listas se filtran y ordenan en SQL (`RadarList`), con los textos siempre como parámetros.

Son 16 tablas `radar_*`. Las tres últimas, y las columnas nuevas, llegaron con una migración automática de la versión 5 a la 6 que conserva todo lo anterior. La limpieza diaria nunca borra lo marcado, seguido o
analizado.

## Gasto

`AiEngine` es el único camino hacia el proveedor. Antes de llamar reserva el **peor caso** (entrada estimada + salida máxima, al precio más
caro entre las rutas del modelo). Si la suma podría superar el límite, no se envía. Después anota el coste que informa el proveedor. Si la
conexión se corta a medias, anota una estimación.

El radar tiene su propia bolsa (`Purse`), que se comprueba además del límite general: gasta de los dos.

## Privacidad

| Dato | Dónde está | Sale del teléfono |
|---|---|---|
| Clave de API | Cifrada con AES-GCM; la clave de cifrado está en Android Keystore | Solo hacia `api.openuncensored.com` |
| Conversaciones, recuerdos, registro | Room, sin copia de seguridad en la nube | Mensajes recientes y recuerdos relacionados, al conversar |
| Texto de la pantalla | Memoria, no se guarda | Al hacer una tarea o pedir un resumen |
| Capturas | Memoria, no se guardan | Solo con el permiso activado |
| Fotos del asistente visual | Se borran al leerlas | Solo si lo confirmas: una copia reducida y sin ubicación, o solo el texto |
| Perfil de intereses | Room | Solo si lo exportas |
| Notificaciones | No se guardan | No |
| Habilidades, versiones y estadísticas | Room | No. Al exportar, sin tus valores. Si pides «Preguntar a la IA», el texto visible de esa pantalla va a OpenUncensored |
| Tema de una investigación | Room | Hacia el buscador y las páginas visitadas; con clave, también hacia OpenUncensored |

Contraseñas, tarjetas, códigos y claves se sustituyen por «[oculto]» antes de guardar o enviar. Es un filtro por patrones: ayuda, pero no
reconoce cualquier secreto posible.

La base de datos no está cifrada aparte: depende del cifrado y del aislamiento de Android.

## Permisos que no se piden

Ni acceso a todos los archivos (se usan carpetas elegidas por ti), ni mostrar sobre otras aplicaciones, ni contactos, SMS, ubicación o cámara. El asistente visual
abre la aplicación de cámara del teléfono, que es la que tiene el permiso.

## Termux

`CommandReviewer` separa la orden en programa y argumentos, y solo acepta una lista de programas y opciones. Se lanza con `RUN_COMMAND` sin
intérprete, así que `;`, `|`, `>` o `$()` no existen. Ejecutar un `.py` o instalar paquetes sí ejecuta código ajeno: por eso es riesgo alto y
pide una segunda confirmación.
