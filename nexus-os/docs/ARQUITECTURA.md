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

- El modelo solo puede devolver una acción de una **lista cerrada** (`AgentAction`). Lo demás ni siquiera se puede representar.
- `ActionPolicy` decide permitir, confirmar o bloquear. Es código fijo: ni el modelo ni el texto de una página pueden cambiarlo.
- Tras una confirmación se vuelve a leer la pantalla y se localiza el mismo elemento. Si cambió, no se pulsa nada.
- «Terminado» solo cuenta como comprobado si el texto que lo prueba está en pantalla.
- Se detiene con confianza baja, tres acciones sin efecto, repeticiones, dos respuestas no válidas, pantalla protegida o límite de pasos.
- La pantalla llega al modelo entre marcas y descrita como datos, para reducir el riesgo de que una web le dé órdenes. Reduce, no elimina:
  la garantía real es la política de acciones.

**Lectura de pantalla.** Primero el árbol de accesibilidad: exacto, gratis e inmediato. Solo si apenas hay texto y hay una sesión de captura
activa se toma **una** imagen y se lee con ML Kit dentro del teléfono. La imagen sale del teléfono únicamente con «Enviar capturas» activado.

## Gasto

`AiEngine` es el único camino hacia el proveedor. Antes de llamar reserva el **peor caso** (entrada estimada + salida máxima, al precio más
caro entre las rutas del modelo). Si la suma podría superar el límite, no se envía. Después anota el coste que informa el proveedor. Si la
conexión se corta a medias, anota una estimación.

## Privacidad

| Dato | Dónde está | Sale del teléfono |
|---|---|---|
| Clave de API | Cifrada con AES-GCM; la clave de cifrado está en Android Keystore | Solo hacia `api.openuncensored.com` |
| Conversaciones, recuerdos, registro | Room, sin copia de seguridad en la nube | Mensajes recientes y recuerdos relacionados, al conversar |
| Texto de la pantalla | Memoria, no se guarda | Al hacer una tarea o pedir un resumen |
| Capturas | Memoria, no se guardan | Solo con el permiso activado |
| Notificaciones | No se guardan | No |

Contraseñas, tarjetas, códigos y claves se sustituyen por «[oculto]» antes de guardar o enviar. Es un filtro por patrones: ayuda, pero no
reconoce cualquier secreto posible.

La base de datos no está cifrada aparte: depende del cifrado y del aislamiento de Android.

## Permisos que no se piden

Ni acceso a todos los archivos (se usan carpetas elegidas por ti), ni mostrar sobre otras aplicaciones, ni contactos, SMS, ubicación o cámara.

## Termux

`CommandReviewer` separa la orden en programa y argumentos, y solo acepta una lista de programas y opciones. Se lanza con `RUN_COMMAND` sin
intérprete, así que `;`, `|`, `>` o `$()` no existen. Ejecutar un `.py` o instalar paquetes sí ejecuta código ajeno: por eso es riesgo alto y
pide una segunda confirmación.
