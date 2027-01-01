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
batería y con *Ajustes → Reducir movimiento*. Si el teléfono va justo, baja una vez de 90 a 56 líneas. El estado también se dice con texto.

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
- El Radar anotaba como «última actualización correcta» un intento en el que ninguna fuente había contestado.

