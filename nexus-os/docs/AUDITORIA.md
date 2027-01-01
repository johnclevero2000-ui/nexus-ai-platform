# Auditoría del 1 de enero de 2027

Empezó por un error real de CODE en el teléfono: «El modelo dejó de proponer acciones sin terminar la tarea». Se leyó el código de las partes que gastan,
programan, guardan o controlan algo. Los fallos se encontraron leyendo el código y probando frases reales; las pruebas se escribieron con el arreglo y no se
ejecutaron contra la versión anterior.

Sin prueba automática propia, revisados solo en el código: el resumen del Radar con la aplicación cerrada, el cambio de zona horaria, el aviso de notificaciones
apagadas, el corte de red a mitad de una consulta, la espera de DuckDuckGo, el panel de voz sin resultado, la orden dictada con NEXUS ocupado y el fallo
pasajero del almacén de claves (se prueba que una clave dañada se descarta, no el fallo pasajero).

## CODE

| Fallo | Arreglo |
| --- | --- |
| Si el modelo escribía mal una acción, NEXUS le contestaba «no hay acciones» en vez de decirle qué estaba mal, y se rendía a la segunda | Recibe el motivo exacto, cómo se escribe y un ejemplo |
| Una acción correcta se rechazaba por traer una explicación de más, o por llamar `file` a `path` | Se entienden las formas habituales. Al cambiar o ejecutar, un dato desconocido se sigue rechazando |
| Un `{}` dentro de la explicación, como `function() {}`, se tomaba por la respuesta | Se busca el objeto con la forma acordada. Una respuesta cortada no se ejecuta a medias |
| El modelo económico podía quedarse atascado | A la segunda respuesta inútil se pasa, una sola vez, a uno mejor. Nunca si elegiste tú el modelo o si no cabe en el límite de la tarea |
| No se podía reescribir entero un archivo pequeño | Se puede si no pierde contenido, y siempre pide permiso |
| Las respuestas largas se cortaban tres veces seguidas | Se repiten con más espacio, si el límite lo permite |
| «Terminado» sin haber cambiado nada | El informe lo dice |
| «Qué ha hecho» no explicaba el atasco | Muestra el motivo |

## Recordatorios y rutinas

| Fallo | Arreglo |
| --- | --- |
| «Recuérdame el lunes a las 7…» quedaba para hoy | Entiende días de la semana, fechas y el día lejos de la hora |
| «Todos los días a las 8» avisaba una sola vez | Crea una rutina que solo avisa |
| «Mañana a las 3» era de madrugada | Entre la 1 y las 5, sin decir más y para otro día, es por la tarde |
| Una rutina dejaba de repetirse para siempre si fallaba una orden o si Android cerraba la aplicación justo después | La siguiente se programa antes de empezar, y al abrir NEXUS se recuperan las que falten |
| El resumen del Radar se cancelaba a sí mismo si la aplicación estaba cerrada a esa hora | Arrancar ya no toca lo programado |
| Al cambiar la hora o la zona horaria, las rutinas quedaban desfasadas | Se recalculan |
| Con los avisos apagados en Android, el recordatorio se perdía en silencio | Se avisa al crearlo |

## Datos, clave y gasto

| Fallo | Arreglo |
| --- | --- |
| Borrar una conversación que esperaba respuesta podía cerrar la aplicación | Se detiene antes, y nada escribe en una conversación borrada |
| Un fallo pasajero del almacén seguro de Android borraba la clave guardada | Solo se borra si es irrecuperable |
| Un corte de red a mitad de una consulta no se sumaba al gasto | Se anota una estimación |
| En una copia recuperada, el enlace a un informe podía abrir otro distinto, y las reglas de permiso no viajaban | Corregido |
| La memoria guardaba «vivo en Lima» de «ya no vivo en Lima» | Entiende la negación |

## Voz, pantalla y búsqueda

| Fallo | Arreglo |
| --- | --- |
| Una orden dictada mientras NEXUS trabajaba se perdía sin aviso | Lo dice |
| Si no se entendía nada, el panel de voz se quedaba en «Preparando el micrófono…» | Lo explica y deja reintentar |
| El agente de pantalla podía parar por «no estoy seguro» solo porque el modelo no indicaba su confianza | Lo sensible sigue pidiendo permiso; callarse ya no cuenta como duda |
| Una búsqueda sin resultados apagaba DuckDuckGo hasta cerrar la aplicación | Descansa diez minutos |
| Un fallo suelto en segundo plano cerraba NEXUS | Se anota y termina solo esa tarea |

## Mejoras

- Cuentas sin internet ni gasto: «15 % de 230», «cuánto es 25 por 4»
- «Sube un poco el volumen», «volumen al máximo», «apaga el flash», «me dices la hora»
- Se puede mirar otra conversación mientras una responde
- Más separación entre botones cuando pasan a otra línea

## Qué no cubre

No se ha probado con tu clave ni con modelos reales: las pruebas usan un proveedor simulado. Un modelo económico puede seguir fallando en tareas grandes.
Las rutinas pueden retrasarse unos minutos con el teléfono en reposo; los recordatorios de una sola vez, no.

## Comprobado en la 0.9.111

- Núcleo lógico: 184 de 184
- Android 15 y 16 emulados: 131 de 131, más las 11 del diseño. Android 14: 125 y las 11 del diseño; otras 6 se omitieron porque ese servidor no llegaba a GitHub ni a Termux
- Actualizar encima desde la 0.9.109, en Android 15: conserva historial, recordatorio y alarma
- Permisos, componentes, identificador, base de datos y firma: iguales que en la 0.9.109
