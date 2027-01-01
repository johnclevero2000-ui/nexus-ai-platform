# Diseño rojo y negro (0.9)

El mismo NEXUS OS con otra cara: no cambian las funciones, los datos, la base (versión 8), el identificador, los permisos ni la firma.

## Rutas antes y después

| Antes (0.8.99) | Ahora (0.9) |
| --- | --- |
| Barra con siete secciones | Barra con cinco: Inicio, Radar, Code, Ajustes y Más |
| NEXUS | Inicio |
| Historial, Rutinas, Consumo | Más → Historial, Rutinas, Consumo |
| Agentes, desde el chat | Botón en Inicio y Más → Agentes. Sus límites, en el engranaje |
| Archivos, Terminal, Investigar, Mis habilidades, Asistente visual | Más → Rutinas → Herramientas. Investigar está también en Inicio |
| Memoria, Aplicaciones protegidas, Diagnóstico, Copia de seguridad | Ajustes, y su buscador las encuentra |
| Radar, con todas sus pestañas en fila | Resumen, Para ti y Tendencias a la vista; el resto en la cuadrícula Más |
| Code, con todas sus secciones en fila | Resumen, Proyectos, Editor y Herramientas; ahí están Agente, Explorador, Cambios, Vista previa, Terminal, GitHub, Pruebas, Compilaciones, Historial y Configuración |
| Historial en una sola lista | Chats, Tareas y Actividad, por días, con búsqueda y filtros |

**Atrás** vuelve al lugar de donde venías. Los avisos, la voz y las habilidades usan los mismos destinos internos de antes.

## El núcleo animado

`Pulse` decide el estado con lo que la aplicación ya sabe; nunca pregunta a una IA. Si hay varios a la vez, manda el primero:

1. **Error**: el último turno o la última tarea fallaron y no lo has cerrado
2. **Escucha**: el micrófono que ya usaba NEXUS está abierto
3. **Ejecuta**: controla el teléfono o usa una herramienta
4. **Piensa**: espera la respuesta del modelo
5. **Reposo**

Se dibuja en el teléfono, sin GIF, vídeo ni red. Se detiene si la pantalla no se ve, si Android tiene las animaciones apagadas, con el ahorro de
batería y con *Ajustes → Reducir movimiento*. Si el teléfono va justo, baja una vez de 90 a 56 líneas. El tamaño
pequeño, junto a «Pensando…», se dibuja en memoria y no con la GPU: con ella, el emulador de Android 15 y 16 llegaba a cerrarse. El estado también se dice con texto.

## Piezas

- `ui/Theme.kt`: colores, letra y componentes comunes. Ninguna pantalla define sus propios colores de marca
- `ui/NexusCore.kt`, `nexus/motion/NexusFlow.java` y `NexusWaveView.java`: el núcleo
- `core/motion/Pulse.kt`: prioridad de los cinco estados, con pruebas sin teléfono
- `ui/Root.kt`: barra, hoja Más y recorrido
- `core/ai/ModelNames.kt`: nombre corto de un modelo solo si su familia es conocida; si no, se enseña el identificador

## Diferencias con la propuesta

- **Nivel de voz:** el núcleo se mueve con el volumen solo si el reconocedor de Android lo informa. Si no, usa el movimiento normal de «Escucha».
- **Letra de la barra:** crece hasta un 130 %. Con más, los cinco nombres se pisarían. El resto respeta el tamaño que tengas en Android.
- **Letra al 200 % en pantallas estrechas:** los datos pasan a una columna, el dibujo del Radar se retira y «Agentes» queda solo con su icono.
- **Datos que no existen no se rellenan:** si no hay compilación, prueba o precio, la pantalla dice «ninguna» o «coste desconocido».

## Arreglos encontrados al probarlo

- Si Android desconectaba el servicio de pantalla justo al mostrar el panel flotante, la aplicación se cerraba. Ahora sigue. Una pregunta de permiso que
  no se puede enseñar cuenta como «no», y una tarea se detiene si no se puede mostrar DETENER.
- El Radar borraba el aviso de una fuente que había fallado si el paso siguiente no tenía nada que consultar.
- Al crear una rutina, el teclado tapaba Guardar y Cancelar.
- El panel de NEXUS aparecía en su propia captura y empeoraba la lectura del texto. Ahora se tapa antes de leer.
- El Radar anotaba como «última actualización correcta» un intento en el que ninguna fuente había contestado.

## Pruebas (31 de diciembre de 2026, versión 0.9.109)

| Prueba | Resultado |
| --- | --- |
| Pruebas del núcleo lógico, sin teléfono | 176 de 176 |
| Diseño en Android 14, 15 y 16 emulados | 11 de 11 en cada uno |
| Resto de funciones en Android 14, 15 y 16 emulados | Pasan. En Android 14 una del Radar falló a la primera y pasó al repetirla |
| Anchos de 320, 360, 400 y 430 dp con letra al 100, 130 y 200 % | Barra, escritura y acciones enteras en las 12 combinaciones |
| Los cinco estados, su prioridad, cancelar y error | Pasan, y también 60 cambios seguidos |
| Núcleo parado | Fuera de la pantalla, con «Reducir movimiento», con ahorro de batería y sin animaciones en Android |
| Consumo del núcleo | 0 bytes de red y ningún micrófono abierto |
| Rendimiento en el emulador, sin GPU real | De 8 a 9 dibujos por segundo; de 2 a 3 ms por dibujo en el hilo de la pantalla, y de 4 a 7 ms el pequeño |
| APK que se entrega: recorrido, reinicio y recordatorios | Pasa en las tres versiones |
| Permisos, identificador y firma frente a la 0.8.99 | Iguales |
| Actualizar encima desde la 0.8.99 | Conserva historial, recordatorio y alarma, en Android 15 |

## Pendiente de comprobar en un Samsung real

- Fluidez del núcleo y batería con la pantalla abierta un rato
- Movimiento con tu voz al dictar
- TalkBack hablado: las etiquetas están puestas, pero no se ha escuchado
- Cómo se ve con la letra y el tamaño de pantalla que uses
- Una consulta real con tu clave: las pruebas usan un proveedor simulado y no gastan
