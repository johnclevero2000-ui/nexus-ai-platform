# Evaluación de MM-Freefall y Stark Vision

Lectura del código fuente hecha el 30 de diciembre de 2026. No se ejecutó, compiló ni instaló ninguno de los dos proyectos. Todo lo que sigue sale de leer los archivos en el commit indicado.

## MM-Freefall

- Repositorio: https://github.com/hidecard/mm-freefall
- Commit evaluado: [`201ad9074a97017a5e85a6dfbfd3fc7ad63bb81f`](https://github.com/hidecard/mm-freefall/tree/201ad9074a97017a5e85a6dfbfd3fc7ad63bb81f)
- Versión publicada: 0.1.0. El README ya describe la 0.2.0, todavía sin publicar.
- Licencia: MIT, © 2026 Smith (hidecard). Su NOTICE dice que se inspira en `walidboulanouar/freefall` (MIT) sin copiar su código.
- Hecho con: Flutter para la pantalla, Go para el planificador, Rust para la lógica común y Kotlin para el servicio de accesibilidad.

### Qué hace de verdad en Android

Su servicio de accesibilidad declara `canRetrieveWindowContent=false`: no puede leer la pantalla. En Android solo pulsa, desliza, vuelve atrás y va al inicio **por coordenadas**. Encontrar un botón por su nombre y escribir texto no están conectados; su propio código lo dice. El manejo completo es para escritorio (Windows y macOS).

### Comparación con el agente de NEXUS OS

| | MM-Freefall | NEXUS OS | Mejor |
|---|---|---|---|
| Leer la pantalla | No en Android | Accesibilidad, OCR y visión | NEXUS |
| Encontrar botones y escribir | No en Android | Sí, con comprobación | NEXUS |
| Comprobar el resultado | Marcas de «hecho» en el texto | Texto esperado y cambios reales en pantalla | NEXUS |
| Tareas enseñadas | No | Habilidades por demostración | NEXUS |
| Defensa ante órdenes escondidas | Trata la pantalla como datos | Lo mismo, más retirada del texto y modo de alerta | NEXUS |
| Órdenes instantáneas sin modelo | Lista exacta, con «otra vez» | Mucho más amplia, pero sin «otra vez» | Se mejoró |
| Ensayo sin ejecutar | Es el modo de inicio | No existía | Se añadió |
| Reglas del usuario | Paquetes de reglas y notas por aplicación | Solo aplicaciones bloqueadas | Se mejoró |
| Registro de pasos | Estado de cada paso y tiempo por etapa | Solo la acción | Se mejoró |
| Límite de acciones por plan | 20 | 15 por defecto, configurable | Igual |
| Confirmar acciones sensibles | Sí | Sí, con más contexto | NEXUS |

### Qué se incorporó

Todo está escrito en Kotlin desde cero, sin copiar código y sin añadir Flutter, Go ni Rust.

1. **«Otra vez», «un poco más», «un poco menos»** (`Followup`). Solo se repite lo inofensivo: un recordatorio o una nota no se duplican.
2. **Ensayo** (`Simulation`): «simula abre YouTube y busca huaynos» enseña los pasos, cuáles pedirían permiso y cuáles están prohibidos. No toca nada ni gasta.
3. **Reglas propias** (`UserRules`, en Ajustes → Reglas del agente): palabras y aplicaciones que siempre piden permiso. Solo pueden endurecer las protecciones.
4. **Historial con resultado y duración**: cada paso guarda si se comprobó, falló, no tuvo efecto o no se hizo, y cuánto tardó.
5. **Menos llamadas al modelo**: lo que se resuelve con lo anterior ya no llega a la IA.

### Qué se descartó y por qué

- Sus reglas por paquetes: las habilidades aprendidas ya cubren ese caso y se comprueban en pantalla.
- El modo «guía», que señala dónde pulsar: necesita encontrar el elemento, y para eso NEXUS ya puede pulsarlo.
- Su servidor en Go y su núcleo en Rust: harían la aplicación más grande sin aportar nada que falte.

## Stark Vision

- Repositorio: https://github.com/joencrypts/stark-vision
- Commit evaluado: [`012cc1c06dd7e50fa8bfa8f3cb2c987feae3cd40`](https://github.com/joencrypts/stark-vision/tree/012cc1c06dd7e50fa8bfa8f3cb2c987feae3cd40)
- Licencia: MIT, © 2026 MR Dula Solutions y joencrypts (modificaciones). Es una adaptación de VisionClaude.
- Qué es: una aplicación para preguntar a un modelo de visión sobre lo que ve la cámara del teléfono o unas gafas de Meta.

### Qué hace de verdad

- Envía **una imagen por pregunta**, y solo al pulsar «enviar». Nunca vuelve a mandar imágenes antiguas.
- Modos de preguntar, describir, leer y traducir, con instrucciones fijas.
- Reduce la imagen a 1.536 píxeles y la vuelve a guardar, con lo que pierde la ubicación.
- No tiene OCR en el teléfono: hasta leer un cartel necesita un modelo de pago.
- Depende del SDK de las gafas de Meta y admite proveedores como OpenRouter, que en NEXUS está descartado.

### Qué se incorporó

El **Asistente visual** (Rutinas → Asistente visual), con código propio:

1. Una imagen por pregunta, con vista previa y confirmación del coste máximo.
2. **Leer y traducir gratis en el teléfono**, algo que Stark Vision no hace.
3. **Preguntar solo con el texto leído**, sin mandar la imagen: es la forma más barata de consultar un documento o un cartel.
4. La copia que se envía mide como mucho 1.024 píxeles y no lleva ubicación.
5. La foto la hace la aplicación de cámara: NEXUS no pide permiso de cámara y borra la foto al leerla.
6. Dictado de la pregunta y lectura de la respuesta en voz alta.

### Qué se descartó y por qué

- El SDK de Meta, la pasarela de escritorio y los demás proveedores: son dependencias innecesarias para NEXUS.
- La cámara en continuo: gasta batería y tokens sin que lo pidas.

## Atribución

No se copió código de ninguno de los dos, así que sus licencias no obligan a incluir avisos dentro de la aplicación. Se citan aquí, y en los comentarios de `Simulation.kt` y `VisualAssistant.kt`, como origen de las ideas.
