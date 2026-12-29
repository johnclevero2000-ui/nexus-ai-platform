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
| La captura incluía lo que se veía detrás de un aviso, incluso una contraseña | Android emulado | Se recorta a la ventana activa antes de leer o enviar |
| «Escribe hola y envíalo» se tomaba como texto literal al resolverlo sin IA | Android emulado | Si detrás de la «y» hay otra orden, decide la IA |
| «Compartir informe» podía cerrar la aplicación | Android emulado | El texto con «%» ya no se interpreta como formato |
| El script de firma podía sobrescribir una firma si GitHub no respondía, y su respaldo no iba cifrado | Revisión pedida por el usuario | Se detiene ante la duda; respaldo cifrado; 18 pruebas |
| El agente pedía permiso hasta para navegar por los ajustes | Android emulado | Solo pregunta en botones e interruptores |

## Límites conocidos

- **Informes:** NEXUS comprueba citas y cifras, no la interpretación. Un informe puede estar bien citado y aun así equivocarse; revisa lo importante
  en las fuentes.
- **Buscadores:** pueden pedir verificar que eres una persona. NEXUS no intenta saltárselo: usa el siguiente o se queda con Wikipedia.
- **Páginas de pago o con sesión** no se leen: el lector no usa tus cuentas. Los PDF de internet tampoco, por ahora.
- **La copia de seguridad** todavía no incluye los informes; guárdalos en PDF.
- **Ningún modelo real ha respondido todavía.** Hace falta tu clave: se prueba desde *Ajustes → Diagnóstico*.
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
