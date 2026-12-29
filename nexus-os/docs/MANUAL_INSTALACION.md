# Instalar NEXUS OS desde tu Android

Todo se hace en el teléfono. Los nombres de los menús son los de Samsung y pueden variar un poco según la versión.

## 1. Descargar la APK

1. Abre el repositorio en el **navegador**, con tu sesión de GitHub iniciada. El repositorio es privado: sin sesión, el enlace da error 404.
2. Entra en **Releases** y toca **NEXUS-OS.apk** en la versión más reciente. No hay que descomprimir nada.

## 2. Instalar

1. Toca la APK. Si Android lo pide, permite que *Mis archivos* instale aplicaciones desconocidas.
2. Si aparece un aviso de **Bloqueador automático**, está en *Ajustes → Seguridad y privacidad → Bloqueador automático*. Es una protección de
   todo el teléfono: si la desactivas para instalar NEXUS, vuelve a activarla al terminar.
3. Play Protect puede avisar de que no conoce al desarrollador. Es normal en una aplicación que compilas tú.

**Actualizar:** instala la nueva encima y conservarás tus datos. Si dice que la aplicación no se instaló por un conflicto, cambió la firma (ver
el apartado 9): tendrás que desinstalar primero, y eso borra conversaciones, recuerdos y clave.

## 3. Añadir tu clave

1. Crea una clave en openuncensored.com/credits. **No la pegues en el repositorio ni en un chat.**
2. En NEXUS: **Ajustes → Añadir clave**, y luego **Probar**. Verás tu saldo; no gasta tokens.
3. En **Consumo**, revisa los límites. Vienen en US$0.10 al día y US$2 al mes. Pon también un límite en tu cuenta del proveedor.

Sin clave ya funcionan las órdenes locales: linterna, volumen, recordatorios, abrir aplicaciones, notificaciones, hora, batería.

## 4. Permitir el control de pantalla

1. **Ajustes (de NEXUS) → Controlar la pantalla → Acepto, abrir ajustes**.
2. En Android: **Aplicaciones instaladas → NEXUS OS** y actívalo.
3. Si aparece **Ajuste restringido**: ve a *Ajustes → Aplicaciones → NEXUS OS → ⋮ (arriba a la derecha) → Permitir ajustes restringidos* y
   repite el paso 2. Android pone esta barrera a toda aplicación instalada fuera de una tienda.

Este permiso es potente: deja leer y pulsar lo que hay en pantalla. NEXUS solo lo usa cuando pides una tarea o tocas el botón flotante.
Puedes apagarlo cuando quieras en el mismo sitio.

## 5. Otros permisos (opcionales)

| Permiso | Para qué |
|---|---|
| Micrófono | Dictar órdenes |
| Mostrar avisos | Recordatorios y resultado de las rutinas |
| Leer notificaciones | «Lee mis notificaciones» |
| Capturar la pantalla | OCR en aplicaciones cuyo texto no es accesible, como juegos. Android pregunta en cada sesión |
| Enviar capturas a OpenUncensored | Que un modelo de visión vea la imagen. Está apagado de fábrica |

Para que las rutinas no se retrasen, quita a NEXUS de las aplicaciones en suspensión: *Ajustes → Batería → Límites de uso en segundo plano*.

## 6. Usarlo

- **Órdenes sin gasto:** «enciende la linterna», «recuérdame llamar a mamá mañana a las 8», «recuerda que soy alérgico al polvo», «abre YouTube».
- **Conversar:** escribe o toca el micrófono.
- **Tareas de varios pasos:** «abre YouTube y busca huaynos». Verás cada paso en el panel flotante.
- **Hacer un informe:** «haz un informe sobre el volcán Huaynaputina», o *Rutinas → Investigar* para elegir la profundidad. Se guarda y se comparte en PDF.
- **Enseñar una tarea:** abre la aplicación, toca **ENSEÑAR** junto al botón flotante, hazla una vez y pulsa **FINALIZAR**. Revisa los pasos, ponle nombre y
  apruébala. Está en *Rutinas → Mis habilidades*.
- **Repetirla:** «ejecuta la habilidad buscar producto con producto zapatillas», o el botón ▶. No gasta tokens.
- **Si se equivoca:** **PAUSAR** → *Enseñar el paso*. Después apruebas o descartas el cambio.
- **Leer o resumir una página:** ábrela y toca el botón flotante **N**.
- **Parar:** botón rojo **DETENER**, bajar el volumen con el botón físico, o decir «detente» en NEXUS.

Antes de enviar, comprar, borrar, publicar o aceptar algo, NEXUS te pregunta. Si no respondes en un minuto, no lo hace. No entra en bancos,
billeteras ni gestores de contraseñas, y se detiene ante contraseñas y códigos.

## 7. Comprobar que todo funciona

En **Ajustes → Diagnóstico**:

1. **Probar todo**: permisos, OCR, lectura de pantalla, agente, navegador, Termux, voz y batería. No gasta tokens.
2. Con tu clave: **Respuesta de un modelo real**, **Modelo de visión** y **Agente con IA**. Gastan muy poco y muestran su coste.
3. **Reconocimiento de voz** y **¿Se escucha?** necesitan que hables y escuches.

**Compartir informe** crea un texto sin tu clave, conversaciones ni recuerdos.

## 8. Termux (opcional)

1. Instala Termux desde **F-Droid** o desde su página de GitHub y ábrelo una vez.
2. Dentro de Termux escribe:

   ```
   mkdir -p ~/.termux && echo "allow-external-apps=true" >> ~/.termux/termux.properties
   ```

3. Cierra Termux del todo y vuelve a abrirlo.
4. En NEXUS: **Ajustes → Usar Termux**, y luego **Rutinas → Terminal**. Nada se ejecuta hasta que pulses *Ejecutar*.

Para usar `git`, `python` o `node`, instálalos antes en Termux con `pkg install git python nodejs`.

## 9. Firma permanente

Android solo acepta actualizaciones con la misma firma. `scripts/crear-firma.sh` la crea en tu teléfono, guarda un respaldo cifrado en Descargas y la
deja en los Secrets del repositorio, iguales para todas las ramas. En Termux:

```
pkg install -y openjdk-17 gh
gh auth login --hostname github.com --git-protocol https --web
termux-setup-storage
gh api "repos/johnclevero2000-ui/nexus-ai-platform/contents/nexus-os/scripts/crear-firma.sh?ref=nexus-os" -H "Accept: application/vnd.github.raw" > firma.sh
bash firma.sh --revisar
bash firma.sh
```

- Se niega a continuar si el repositorio ya tiene una firma o si no puede comprobarlo.
- El respaldo `nexus-firma-respaldo.p12` solo se abre con la contraseña que elijas. Guárdalos en sitios distintos: sin ellos ni los Secrets no
  podrás publicar actualizaciones.
- No compartas la carpeta `nexus-firma` de Termux.

Sin firma permanente, las compilaciones usan una provisional que caduca. El diagnóstico de la aplicación indica cuál tienes.
