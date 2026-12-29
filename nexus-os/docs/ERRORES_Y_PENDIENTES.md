# Errores y pendientes

## Corregidos durante el desarrollo

| Error | Cómo se detectó | Solución |
|---|---|---|
| Cancelar una consulta tardaba 20 s en cortar la red | Prueba de código | La cancelación vuelve al instante y la conexión se cierra aparte |
| La compilación fallaba a veces por el esquema de la base de datos | GitHub Actions | Complemento oficial de Room y esquema guardado en el repositorio |
| Quitar el acceso a una carpeta daba error | Android emulado | Se libera el permiso del árbol, no el del documento |
| Un número de tarjeta escrito en el chat quedaba en el historial | Revisión de capturas | Los secretos se ocultan antes de guardar y de enviar |
| El botón flotante tapaba la propia aplicación | Revisión de capturas | Se oculta mientras NEXUS está a la vista |
| El agente podía decidir sobre una copia antigua de la pantalla | Android emulado | Se vacía la caché de accesibilidad antes de cada lectura |
| Una captura podía incluir otra ventana protegida en pantalla dividida | Revisión tras un fallo | Si hay alguna ventana protegida a la vista, no se captura (falta probarlo en pantalla dividida) |

## Límites conocidos

- **Sin clave no se ha hablado con ningún modelo real.** Hasta ahora solo se ha consultado el catálogo público.
- **Rutinas:** Android puede retrasarlas para ahorrar batería. Los recordatorios sí son puntuales.
- **Ocultar secretos** funciona por patrones: no reconoce todo. No escribas contraseñas en el chat.
- **Aplicaciones protegidas:** los bancos se reconocen por nombre. Si usas uno que no aparece marcado, añádelo en *Ajustes → Aplicaciones protegidas*.
- **Aplicaciones con protección de captura** salen en negro. Es una decisión de Android y se respeta.
- **Páginas web:** un texto malicioso puede intentar engañar al modelo. Las acciones sensibles piden permiso, pero lee siempre lo que apruebas.
- **La clave de firma** en la caché de GitHub caduca tras unos 7 días sin compilar. El manual explica cómo fijarla.

## Dónde ver los errores

En la aplicación: *Historial → Actividad y errores*. Guarda 30 días, incluye el último cierre inesperado y no sale del teléfono.
