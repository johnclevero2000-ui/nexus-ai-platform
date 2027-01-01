# Seguridad de NEXUS CODE

La regla de fondo: lo que escribe un modelo es solo texto. NEXUS lo lee, comprueba que pide algo de una lista cerrada y decide con reglas que viven en el código de la aplicación. Ni la respuesta de un modelo ni un archivo del proyecto pueden cambiarlas.

## Qué puede tocar el agente

- Solo la carpeta privada del proyecto abierto. Las rutas con `..`, las absolutas y los enlaces simbólicos se rechazan antes de abrir nada.
- Las herramientas son 27, con argumentos de tipo y tamaño fijos. Una herramienta que no existe, o un argumento de más, se rechaza.
- Cuatro permisos por proyecto: leer, escribir, ejecutar y publicar. De fábrica, todo lo que no es leer pregunta. Publicar no se puede poner en «Permitir».
- Aunque permitas escribir, se pregunta siempre por: flujos de GitHub Actions, `AndroidManifest.xml`, archivos de dependencias, y al borrar.
- No hay función para forzar una rama, borrarla ni fusionar un pull request.

## Claves

- `.env`, `.pem`, `.jks`, `.keystore`, `.p12`, `google-services.json` y similares: el agente no los lee ni los cambia, no se indexan, no viajan a Termux, no entran en el ZIP exportado y no se publican.
- Las claves escritas dentro de un archivo normal se sustituyen por una marca antes de salir hacia la IA, el registro, la memoria o el historial.
- Publicar se detiene si un cambio añade algo que parece una clave.
- El reconocimiento es por patrones: una contraseña corta escrita sin nada que la delate puede pasar. No guardes claves en el código.
- Tu permiso de GitHub se guarda cifrado con el almacén de claves de Android, separado del que usa el Radar, y solo se envía a `api.github.com`.

## Proyectos de otras personas

- Al importar no se ejecuta nada.
- Ejecutar pregunta siempre, aunque lo hayas permitido.
- Si el proyecto contiene texto que intenta dar órdenes a la IA («ignora las instrucciones anteriores…»), ese texto se quita y, desde ese momento, cada acción de la tarea pregunta.
- Los flujos que prepara CODE para compilar en GitHub llevan permiso de solo lectura y ningún secreto.

## Importar un ZIP

Se rechazan las rutas que salen de la carpeta, los enlaces y los ZIP bomba. Hay límite de tamaño total, por archivo, de número de archivos y de proporción de compresión.

## Vista previa y JavaScript

- El proyecto se sirve desde una dirección inventada, sin acceso a archivos del teléfono, sin puentes con la aplicación y sin internet salvo que lo actives.
- Cámara, micrófono, ubicación, descargas y ventanas nuevas están cerrados.
- Al terminar una tarea, la página se abre sola para comprobarla solo si el proyecto es tuyo. El código traído de fuera espera a que pulses «Ver página», y un proyecto que intentó dar órdenes a la IA tampoco se abre solo.
- Los errores de la página llegan al modelo como datos, con los secretos tapados. La miniatura se guarda en la caché del teléfono: no se envía ni entra en la copia de seguridad.
- Cada proyecto tiene su propia dirección en la vista previa: lo que guarda una página no lo ve otra. Los proyectos propios anteriores conservan la dirección que tenían, para no perder lo guardado.
- Al diseñar no se ejecuta el código de la página: la política solo deja correr el trozo de NEXUS que avisa de qué tocaste. Por eso se puede diseñar código traído de fuera.
- Si una página quiere abrir otra dirección, se pregunta antes y se enseña cuál.
- Lo protegido de la IA se apunta fuera del proyecto: ni el agente ni un archivo importado pueden quitar la protección.
- La sesión de un bot de WhatsApp (`creds.json`, `auth_info…`) cuenta como clave: no va a la IA, a GitHub ni al ZIP.
- El simulador de bots corre en el proceso aislado, sin red. NEXUS no se conecta a Telegram ni a WhatsApp.
- El JavaScript de prueba corre en el proceso aislado del navegador y se corta si tarda demasiado.

## Mejorar la propia NEXUS

- Se trabaja sobre una copia. La APK instalada no se modifica a sí misma.
- Solo se publica en ramas `nexus-mejora/…`. Cualquier cambio en `.github/` o en `nexus-os/scripts/` se bloquea: esos archivos deciden cómo se compila, firma y publica.
- Esas ramas las compila un flujo aparte, sin secretos, sin la firma permanente y sin permiso para publicar. La APK de prueba lleva otro identificador (`com.nexus.os.prueba`): se instala junto a la oficial y no ve sus datos.
- Las marcas que activan una versión oficial (`[release]` y parecidas) se quitan de los mensajes de commit.

## Lo que sigue dependiendo de ti

- Leer los cambios antes de aprobarlos. El agente puede equivocarse.
- Dar a GitHub un permiso limitado a los repositorios que elijas.
- Las órdenes en Termux se ejecutan con los permisos de Termux. NEXUS solo acepta una lista de programas y una orden cada vez, pero un programa que tú apruebes puede hacer lo que Termux pueda hacer.

## Permisos de lo que construyes

- Internet va cerrado. Cada proyecto tiene su lista de sitios, con nombre exacto y solo por https; las direcciones de la red de casa no se admiten
- La lista se guarda fuera del proyecto. El agente no puede escribir `permisos.json`, un ZIP no los trae puestos y al copiar a Termux se vuelve a escribir lo que tú aprobaste
- En la vista previa lo hacen cumplir el interceptor y la política de la página, también en redirecciones y WebSocket. En Termux, `web.js`: revisa cada salto, no lleva claves a otro sitio y limita peso, tiempo y cantidad
- `web.js` protege de errores y descuidos del código, no de código malintencionado: en Termux un archivo de Node puede usar la red por su cuenta. Por eso ves y apruebas los cambios antes de guardarlos
- Una clave nunca se escribe en NEXUS ni en la página. Solo su nombre; el valor va en el `.env` de Termux. Las del propio bot no se pueden prestar a tu código
- El servidor de una página no enseña `.env`, `servidor/`, `memoria/` ni archivos ocultos, no sigue enlaces fuera de su carpeta, rechaza peticiones de otras páginas y escucha solo en el teléfono
- Los mensajes automáticos de un bot llegan solo a quien los activa
