# NEXUS AGENTS 1.0

42 perfiles: 41 especialistas y un director. Todos usan modelos de OpenUncensored; lo que cambia es la instrucción, el método y los límites de cada uno. No son 42 inteligencias distintas.

## Usarlo

1. En NEXUS, toca **Agentes** arriba. También está en Rutinas, en la ficha de un proyecto del Radar y en el Agente de CODE.
2. Escribe qué necesitas. El director elige en el teléfono, sin gastar. Puedes cambiarlo.
3. Elige el modo:

| Modo | Quién participa | Respuesta |
|---|---|---|
| Local | Solo dice quién encaja. Sin IA ni internet | — |
| Eco (de fábrica) | Un especialista | Hasta 512 tokens |
| Equipo | Hasta dos, uno detrás del otro | Hasta 900 cada uno |
| Auditoría | Hasta dos y un verificador | Hasta 900 cada uno |

4. Añade material si quieres: un documento, archivos de CODE, proyectos del Radar, fuentes de internet, tu consumo o las herramientas de Termux. Solo aparece lo que esos especialistas pueden usar.
5. **Continuar** enseña el texto exacto que saldría, a quién y el coste máximo. Nada se envía hasta **Autorizar y consultar**.
6. Entre un especialista y otro ves el borrador y decides si pasa.

Por voz o por texto: «qué especialista necesito para revisar planos», «pregunta al especialista de Excel: suma por fechas», «equipo de agentes: mejora mi tienda», «auditoría de agentes: prepara el IPERC». Dejan la consulta preparada; no la envían.

## Qué modelo usa

De fábrica, **Según la consulta**:

- **Económico:** el más barato que alcance el 80 % de la puntuación del mejor modelo de precio parecido.
- **Mayor:** el más barato que alcance el 95 %. Entra cuando un error sale caro (seguridad, electricidad, dinero, contratos), cuando hay que ser preciso (Excel, código, datos), en la verificación final, con mucho material o si la consulta pide analizar, comparar o calcular.

El mayor solo se usa si cabe en el tope de la tarea y si queda al menos la quinta parte del presupuesto mensual de Agents. Si no, sigue el económico y se avisa. El modelo y el motivo se ven antes de autorizar. Con **Repetir con un modelo mayor** lo pides para una vez.

La calidad es la puntuación «intelligence» que publica OpenUncensored en su web, sin clave. Se renueva cada día junto con los precios. Es una medida general: no dice qué tan bien escribe un modelo en español ni si acertará en tu caso. Sin puntuaciones se elige por precio.

Con los datos del 31 de diciembre de 2026: económico `glm-5.3-flash-uncensored` (US$0.11 y US$0.45 por millón de tokens, 49 de 100) y mayor `deepseek-v4.1-flash-1214-uncensored` (US$0.33 y US$1.32, 53 de 100). Antes salía uno de 25 de 100. El chat, el Radar y CODE también descartan ahora los modelos muy por debajo.

## Memoria

- Solo se guarda lo que escribes o decides guardar de una respuesta. El modelo no guarda nada por su cuenta.
- Cada recuerdo es de un especialista y de un proyecto. Para que lo vea otro, lo compartes tú, uno a uno, y solo dentro del mismo proyecto.
- Se puede corregir, fijar, dejar fuera de una consulta y borrar. Entra en la copia de seguridad; lo compartido vuelve como privado.

## Gasto

- De fábrica: US$0.02 por consulta completa y US$0.50 al mes, dentro del límite general de NEXUS. Se aplica el más bajo.
- Antes de cada petición se reserva su coste máximo. La reserva se guarda en la base de datos: sobrevive a un cierre y el chat también la tiene en cuenta.
- Si no se sabe si se cobró (corte a medias, error del servidor, DETENER con la petición en camino), queda **Por revisar** y sigue contando por su máximo. Lo cierras tú en Ajustes. Nunca se repite sola.
- Un modelo sin precio conocido no se usa.

## Seguridad

- Se ocultan claves, códigos, correos, celulares del Perú, DNI y RUC antes de enviar o guardar. Es por patrones: puede tapar un número de nueve cifras que no sea un celular, o no reconocer un dato raro. Por eso ves el texto antes.
- Documentos, páginas, recuerdos y borradores viajan como datos, separados de las instrucciones, y sin las frases que intentan dar órdenes.
- Para usar un recurso hacen falta dos permisos: el del perfil y el del proyecto. De fábrica están apagados ejecutar órdenes y controlar la pantalla.
- Una respuesta nunca ejecuta nada. Las órdenes que proponga pasan por la lista del terminal, se explican y se confirman una por una; la confirmación sirve una vez y caduca en dos minutos.
- El control de pantalla recibe la tarea que escribiste tú, no el texto del modelo, y usa el agente visual de siempre: panel visible, permisos en cada paso delicado y bloqueo en bancos, Yape, contraseñas y códigos.
- Si una respuesta nombra fuentes, normas o enlaces que no estaban en lo enviado, NEXUS añade un aviso al final. Compara textos: no sabe si la norma existe ni si dice eso.
- En temas de salud, obra, seguridad, dinero o trabajo la respuesta es orientación y lo dice.

## Cómo está hecho

- `core/src/main/java/pe/nexus/agents/`: las dos clases del paquete. Solo cambió el perfil de Excel, que ahora pide rangos concretos y un ejemplo. Los perfiles editables están en `agents/profiles/`; `python3 agents/rebuild.py` regenera el catálogo.
- `core/…/core/agents/`: filtro, mensajes, estados de las reservas, recursos y órdenes.
- `app/…/agents/`: `AgentEngine` (autorizaciones, reservas, memoria), `AgentTools` (conexión con CODE, Radar, Termux, documentos, internet y pantalla) y sus ajustes.
- Base de datos de la versión 7 a la 8, solo añade tablas: `agent_projects`, `agent_tasks`, `agent_charges`, `agent_memories`, `agent_shares`.

## Limitaciones

- La selección automática compara palabras. Una frase ambigua puede ir al especialista equivocado: revisa el nombre antes de continuar.
- El material tiene un máximo de 4.000 caracteres por especialista. Un documento largo se recorta y se avisa.
- Sin fuentes añadidas, lo que diga sobre normas o precios actuales no está comprobado.
- Los especialistas no leen la pantalla por su cuenta: eso lo hace el agente visual cuando le pasas la tarea.
- No generan imágenes, audio, planos ni archivos de Excel: responden con texto.

## Resultados de las pruebas (31 de diciembre de 2026, versión 0.8.99)

| Prueba | Resultado |
|---|---|
| Paquete original, `Checks.java` | 138 comprobaciones bien |
| Núcleo, sin teléfono | 173 de 173 |
| Android 14 y 15, emulados | 121 de 121 en cada uno, 16 son de Agents |
| Android 16, emulado | 117 bien y 4 omitidas porque ese servidor no pudo consultar GitHub. Una, la de captura de pantalla, pasó al segundo intento: la captura tardó en arrancar |
| Catálogo y puntuaciones reales de OpenUncensored | Se descargan sin clave y se elige el modelo esperado |
| APK firmada: abrirla, recorrerla y reiniciar | Bien en las tres versiones |
| Actualizar encima, desde 0.7.83 pasando por 0.8.91 y 0.8.93 hasta 0.8.99, en Android 15 | Conserva historial, recordatorio y alarma; Agents abre con sus 42 perfiles |
| Firma | La permanente: `5A:CC:84:E3:…:5F:50:88` |

**Probado de verdad:** catálogo, director, permisos, reservas, memoria, base de datos, pantallas y una orden de lectura (`uname -a`) ejecutada en Termux.

**Probado con un proveedor simulado:** toda respuesta de un especialista. La auditoría de ejemplo llamó a Seguridad, Eléctrica y Verificación, en ese orden, por US$0.0015 ficticios.

**Probado por el usuario en su Samsung, con la 0.8.91:** la selección Local y una consulta real de Excel en modo Eco. La conexión funcionó; la fórmula tenía errores. Falta anotar el modelo y lo que cobró.

**Coste de las pruebas automáticas:** US$0. No usan claves ni saldo.

### Incidencias corregidas

- **La aplicación podía cerrarse** si una tarea terminaba antes de que Android mostrara el aviso fijo. Afectaba a Agents, CODE e investigaciones, también en versiones anteriores.
- **El modelo automático era flojo:** solo miraba el precio.
- **Fuente inventada:** la primera respuesta real citó documentación de Microsoft que nadie le dio. Ahora se le dice que no tiene fuentes, y NEXUS avisa si aun así las nombra.
- **«Comprobado:» y «Pendiente:» vacíos:** los pedía NEXUS. Ya no los pide y quita los apartados sin contenido.
- **Fórmula con un nombre sin definir y un día de más:** el perfil de Excel pide ahora rangos concretos y el límite correcto del mes. Reduce el error; no lo impide.
- «También podría empezar otro» repetía a los ya elegidos.
- Con letra grande, la pregunta siguiente o el aviso de «Detenido» quedaban fuera de la vista. Ahora la pantalla sube sola.
- En teléfonos estrechos, el nombre «Consumo» se cortaba en la barra inferior.
- La prueba con letra grande tocaba el «Ajustes» general en lugar del de Agents. Era un fallo de la prueba, no de la aplicación.

## Pendiente

- **Respuestas reales de OpenUncensored.** Solo hay una, y de antes de estas correcciones. Falta medir su calidad en español, cuánto tardan y cuánto cobran. Los perfiles no convierten a un modelo barato en experto.
- **Un Samsung real.** Solo se han visto dos consultas; el resto se probó en emuladores.
- **Pasar una tarea al control de pantalla.** Se comprobaron el permiso y que recibe tu tarea; no el recorrido completo en otra aplicación desde Agents.
- **Fuentes de internet dentro de Agents.** El buscador ya tenía sus pruebas; añadir sus fuentes a una consulta de Agents no tiene una propia.
- **Documentos reales** largos, escaneados o con tablas. Se probó un texto corto.
- **Entregables profesionales** (IPERC, planos, cálculos, contratos): los revisa y firma una persona competente.
