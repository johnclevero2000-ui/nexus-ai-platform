# Manual de NEXUS CODE

CODE es la pestaña de programación de NEXUS OS. Sirve para crear, editar, probar y publicar proyectos desde el teléfono. No hace falta una computadora ni root.

## Qué funciona sin nada más

Sin internet, sin clave y sin gastar: crear proyectos con plantilla, explorar, editar, buscar, comparar, deshacer, revisar la sintaxis, ver páginas web y ejecutar JavaScript sencillo.

| Para esto | Hace falta |
|---|---|
| Pedir cambios al agente | La clave de OpenUncensored, en Ajustes. Gasta |
| Ejecutar Python, Java, Go… | Termux |
| Importar proyectos públicos | Internet |
| Publicar, ver tus repositorios privados, compilar una APK | Tu permiso de GitHub |

## Crear un proyecto

**Proyectos → Crear proyecto.** Escribe un nombre y elige el tipo. Las diez plantillas ya funcionan antes de tocar nada. Si escribes una idea, queda preparada para el agente; no se ejecuta ni gasta hasta que pulses **Ejecutar**.

También puedes traer un ZIP, una carpeta del teléfono (se copia, la original no cambia) o un repositorio de GitHub.

## Editar

En **Explorador**, toca un archivo. El menú ⋮ de cada archivo permite moverlo, copiarlo, eliminarlo o elegirlo para el agente.

En el **Editor**: guardar, deshacer, buscar y reemplazar y ejecutar están arriba. En ⋮ están formatear, ir a línea, ir a la definición, usos, y el esquema del archivo. Lo que escribes sin guardar se recupera si la aplicación se cierra.

Cada lenguaje dice qué puede hacer: en **Configuración → Qué puede hacer con cada lenguaje** se separa editar, analizar, compilar y ejecutar.

## Pedir algo al agente

1. En **Agente**, elige el modo. **Plan** y **Review** no cambian nada; **Edit** solo toca los archivos que elijas; **Agent** resuelve la tarea completa; **Debug** corrige un error; **Learn** explica.
2. Escribe qué quieres. Verás el modelo, el coste máximo de la primera consulta y el límite de la tarea.
3. Pulsa **Ejecutar**. Puedes pausar o cancelar cuando quieras, también desde el aviso.
4. Cuando quiera cambiar algo, verás las líneas en verde y rojo. Puedes aprobar todo, marcar solo algunos trozos, corregir a mano o rechazar pidiendo otra cosa.
5. Al terminar, el informe separa lo que se comprobó de lo que solo afirma el modelo.

### Diseñar páginas y crear bots

Para algo que no sea una plantilla, abre **Herramientas → Construir**: cuentas la idea, se divide en partes con su coste y cada una se construye y se prueba.

Todo está en [NEXUS Studio](NEXUS_STUDIO.md).

### Ver la página web

Si el agente cambió una página, al terminar NEXUS la abre por dentro, sin internet y sin gastar saldo, y te dice si dio errores. Si los dio y queda margen, se los devuelve una vez al agente para que los corrija, dentro del límite de la tarea.

- La tarjeta de la tarea enseña **cómo quedó**. Pulsa **Ver página** para usarla de verdad; también está en **Resumen** y en **Herramientas → Vista previa**, o di «muéstrame la página».
- **Pantalla completa** quita lo demás. **Computadora** la enseña a 1280 puntos de ancho.
- **Consola** lista los errores, y **Pedir al agente que los corrija** prepara la petición; no gasta hasta que pulses Ejecutar.
- Si la página carga algo de internet, se bloquea y se avisa. **Internet** lo permite.
- NEXUS comprueba que abre sin errores, no que sea bonita ni que cada botón haga lo correcto: eso lo miras tú.
- No se abre sola si el proyecto vino de un ZIP, una carpeta o GitHub, ni si es de React, Vue o parecidos, que hay que compilar antes.

Si se corta la conexión o cierras la aplicación, la tarea queda guardada. **Continuar tarea** te enseña antes qué archivos cambiaron mientras tanto.

## Deshacer

Antes de cada cambio del agente, y al mover o borrar, se guarda un punto. **Historial → Restaurar** vuelve a ese momento. Restaurar también se puede deshacer.

## Termux

Se configura igual que para el resto de NEXUS: Termux de F-Droid o GitHub, `allow-external-apps=true` y el permiso «Usar Termux». CODE copia el proyecto a Termux, sin claves, y ejecuta ahí. Si un programa cambia archivos, **Traer cambios** te los enseña antes de guardarlos.

Para Python: escribe `pkg install -y python` en la sección Terminal. Es una descarga grande.

## GitHub

1. En **GitHub → Tu cuenta**, pulsa **Abrir GitHub** y crea un *fine-grained token*. Elige **Only select repositories** y marca solo los que quieras usar.
2. Permisos: Contents, Pull requests y Workflows en lectura y escritura. Actions en lectura y escritura si quieres compilar.
3. Pega el permiso en NEXUS. No lo escribas en el chat ni se lo mandes a nadie.

Para publicar: **Cambios → Publicar**. Verás el repositorio, el propietario, la rama, el commit de partida, los archivos y el destino. Siempre va a una rama de trabajo, nunca a la principal. Fusionar un pull request lo haces tú en GitHub.

**Sincronizar** trae lo nuevo. Si un archivo cambió en los dos lados, te pregunta con cuál te quedas antes de tocar nada.

## Compilar una APK

1. El proyecto tiene que estar en GitHub y sin cambios pendientes de publicar.
2. **Compilaciones → Preparar flujo** añade el archivo de compilación, con permiso de solo lectura y sin claves. Las plantillas ya lo traen.
3. **Compilar**. Puedes salir: el resultado queda guardado.
4. **Archivos generados** descarga la APK de prueba. Instalarla lo decides tú.

En un repositorio público no gasta minutos. En uno privado se descuentan de los gratuitos de tu cuenta. Si falla, **Corregir con el agente** prepara la petición con el error y los archivos señalados.

## Desde el Radar

En la ficha de un proyecto de GitHub: abrirlo en CODE, ver su arquitectura, explorar, revisar la licencia, compararlo con tu proyecto, crear un proyecto derivado si la licencia lo permite, o preparar una propuesta de mejora para NEXUS.

## Mejorar NEXUS OS

**Self Development → Traer el código.** Pide un plan, revisa los cambios y publícalos en una rama `nexus-mejora/…`. GitHub compila una APK de prueba que se instala junto a la tuya, con otro nombre. La versión oficial la publicas tú aparte.

## Por voz o por texto

En el asistente: «crea una página web», «abre mi proyecto Ventas», «dónde está la función total», «muéstrame los cambios», «ejecuta las pruebas», «compila el proyecto», «corrige los errores de compilación», «cómo va la tarea de código». Las órdenes preparan y abren; lo que gasta, ejecuta o publica se confirma en pantalla.

## Gastos

**Configuración** enseña lo gastado hoy, este mes y en la última tarea, y cuánto contexto se ahorró. De fábrica: US$1.00 al mes para CODE, US$0.05 por tarea, 15 pasos y 3 intentos por error. Todo dentro del límite general de NEXUS.

## Si algo falla

**Diagnóstico → Comprobar** revisa clave, modelos, GitHub, permisos, Termux, espacio, índice y vista previa, sin gastar.
