"""Recorre la APK final como un usuario, solo con toques y texto. Termina con «FINAL OK» si todo respondió."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


def adb(*args, check=False):
    return subprocess.run(["adb", *args], capture_output=True, text=True, check=check).stdout


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb("exec-out", "cat", "/sdcard/ui.xml")
    try:
        return list(ET.fromstring(xml).iter("node"))
    except ET.ParseError:
        return []


def find(text, seconds=20):
    """Busca un texto o descripción, exacto o como fragmento si empieza por «~»."""
    end = time.time() + seconds
    while time.time() < end:
        for n in nodes():
            for value in (n.get("text", ""), n.get("content-desc", "")):
                if value == text or (text.startswith("~") and re.search(text[1:], value)):
                    return n, value
        time.sleep(1)
    print("Textos visibles:", [n.get("text") for n in nodes() if n.get("text")])
    sys.exit(f"FINAL FALLO: no apareció «{text}»")


def tap(text):
    n, _ = find(text)
    a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
    adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
    time.sleep(1.5)


def seen(text, seconds=3):
    """Lo mismo, sin terminar si no está."""
    end = time.time() + seconds
    while True:
        for n in nodes():
            for value in (n.get("text", ""), n.get("content-desc", "")):
                if value == text or (text.startswith("~") and re.search(text[1:], value)):
                    return True
        if time.time() >= end:
            return False
        time.sleep(1)


def seek(text):
    """Baja por la pantalla hasta que aparezca y lo toca."""
    for _ in range(8):
        if seen(text, 2):
            break
        adb("shell", "input", "swipe", "540", "1600", "540", "900", "500")
        time.sleep(1)
    tap(text)


adb("logcat", "-c")
# Sin teclado en pantalla: su corrector cambia lo que se escribe («informe» → «informed»).
for package in {ime.split("/")[0] for ime in adb("shell", "ime", "list", "-s").split()}:
    print("Teclado:", adb("shell", "pm", "disable-user", "--user", "0", package).strip())
adb("shell", "am", "start", "-W", "-n", "com.nexus.os/.MainActivity")
find("¿Qué hacemos hoy?", 40)
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-inicio.png")
tap("Escribe o habla")
adb("shell", "input", "text", "que%shora%ses")
time.sleep(1)
tap("Enviar")
print("Orden local:", find("~^Son las")[1])
tap("Escribe o habla")
adb("shell", "input", "text", "recuerdame%sprobar%sen%s5%shoras")
time.sleep(1)
tap("Enviar")
print("Recordatorio:", find("~^Te recordaré")[1])
tap("Escribe o habla")
adb("shell", "input", "text", "haz%sun%sinforme%ssobre%sel%svolcan%sHuaynaputina")
time.sleep(1)
tap("Enviar")
# Búsqueda y lectura reales en internet, con la APK que se entrega.
print("Informe real:", find("~^Informe listo", 150)[1].replace("\n", " "))
tap("Abrir informe")
find("Compartir PDF")
print("Fragmento:", [n.get("text")[:160] for n in nodes() if "«" in n.get("text", "")][:2])
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-informe.png")
tap("Volver")
# Radar real con la APK que se entrega: sin clave de IA y sin cuenta de GitHub.
tap("Radar")
find("~^Última actualización|^La primera vez|^Buscando")
print("Radar:", [n.get("text") for n in nodes() if re.search("búsqueda|Buscando|consulta|actualización|programar", n.get("text", ""))][:4])
for _ in range(20):
    vistos = [n.get("text") for n in nodes()]
    if "Buscar ahora" in vistos and any(t.startswith("Última actualización") for t in vistos): break
    if "Buscar ahora" in vistos: tap("Buscar ahora")
    time.sleep(8)
print("Radar terminado:", [n.get("text") for n in nodes() if n.get("text")][:24])
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-radar.png")
# Las pestañas nuevas, también en la APK optimizada: R8 puede romper lo que la variante de pruebas no enseña.
for pestana, señal in [("Para ti", "~^LO MEJOR PARA TI"), ("Emergentes", "EMERGENTES"), ("Tendencias", "~Buscar en esta lista|Todavía no hay mediciones|desde que se creó"), ("Modelos IA", "MODELOS IA"), ("APK", "APK ENCONTRADAS"), ("NEXUS LAB", "~^Tecnologías que podrían"), ("Buscar", "BUSCAR EN MI RADAR")]:
    if pestana not in ("Para ti", "Tendencias"): tap("Más secciones de Radar")
    tap(pestana)
    print(f"Pestaña {pestana}:", find(señal)[1])
    adb("shell", "screencap", "-p", f"/sdcard/nexus-shots/final-{pestana.lower().replace(' ', '-')}.png")
# Una ficha de un proyecto real, con su explicación y su compatibilidad.
adb("shell", "am", "start", "-W", "-n", "com.nexus.os/.MainActivity", "--el", "radar", "1")
print("Ficha:", find("Volver al radar")[1], "·", find("~^Fuente: ")[1])
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-ficha.png")
tap("Volver al radar")
tap("Más secciones de Radar")
tap("Recién publicados")
time.sleep(2)
print("Radar recientes:", [n.get("text") for n in nodes() if n.get("text")][12:30])
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-radar-lista.png")
# Android cierra la aplicación al quitar el permiso: tiene que volver a abrirse y decirlo.
adb("shell", "pm", "revoke", "com.nexus.os", "android.permission.POST_NOTIFICATIONS")
time.sleep(2)
adb("shell", "am", "start", "-W", "-n", "com.nexus.os/.MainActivity", "--el", "radar", "0")
print("Sin permiso de avisos:", find("Los avisos están desactivados")[1])
adb("shell", "pm", "grant", "com.nexus.os", "android.permission.POST_NOTIFICATIONS")
# NEXUS AGENTS con la APK que se entrega: los 42 perfiles y la selección local, sin clave.
tap("Inicio")
tap("~^ ?Agentes$")
tap("Especialistas")
print("AGENTS catálogo:", find("~de 42$", 20)[1])
tap("Consultar")
tap("Prepara el IPERC de instalaciones eléctricas")
tap("Local")
tap("Elegir sin IA")
print("AGENTS local:", find("~Seguridad y salud en el trabajo: ", 20)[1][:120].replace("\n", " "))
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-agents.png")
adb("shell", "input", "keyevent", "4")
# NEXUS CODE con la APK que se entrega: sin clave de IA. R8 no debe romper el editor, el índice ni la vista previa.
tap("Code")
tap("Crear o importar un proyecto")
tap("Crear proyecto")
tap("Nombre")
adb("shell", "input", "text", "Final")
seek("Tienda o catálogo")
tap("Crear")
# La página se abre en Diseñar. Su tienda ya funciona: el puente entre la página y NEXUS también pasa por R8.
find("~^Toca un texto", 40)
find("Café tostado", 30)
time.sleep(2)
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-code.png")
tap("Café tostado")
print("DISEÑAR elige:", find("~^En: ", 20)[1])
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-disenar.png")
tap("Volver")
tap("Herramientas")
tap("Explorador")
tap("index.html")
print("CODE editor:", find("~^<!DOCTYPE html>", 30)[1][:30])
time.sleep(3)
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-editor.png")
tap("Herramientas")
tap("Agente")
tap("~Qué quieres que haga en")
adb("shell", "input", "text", "cambia%sel%stitulo")
print("CODE sin clave:", find("~Modelo: |clave|catálogo", 30)[1][:160])
# Crear un bot, probarlo y hablar con él en el simulador: sus archivos van dentro de la APK y el simulador usa el motor de páginas.
tap("Volver")
tap("Herramientas")
seek("Bots")
seek("Crear bot")
tap("Nombre del bot")
adb("shell", "input", "text", "Ayudante")
for paso in (2, 3, 4):
    seek("Siguiente")
    find(f"~Paso {paso} de 4")
seek("Crear bot")
find("Simular", 40)
tap("Probar")
print("BOT:", find("~Verificado en simulador", 60)[1])
tap("Simular")
tap("Escríbele al bot")
adb("shell", "input", "text", "hola")
time.sleep(1)
tap("Enviar al bot")
print("BOT responde:", find("~soy Ayudante", 30)[1][:160].replace("\n", " "))
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-bot.png")
tap("Volver")
tap("Herramientas")
tap("Construir")
find("¿Qué quieres que haga tu bot?")
seek("Añadir")
tap("Qué tiene que hacer")
adb("shell", "input", "text", "Un%sdado")
time.sleep(1)
# El botón del diálogo se llama igual que el de detrás: se pulsa el último.
b = [n for n in nodes() if n.get("text") == "Añadir"][-1]
x1, y1, x2, y2 = map(int, re.findall(r"\d+", b.get("bounds")))
adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
time.sleep(2)
for _ in range(4):
    if seen("1. Un dado", 2):
        break
    adb("shell", "input", "swipe", "540", "900", "540", "1600", "500")
print("CONSTRUIR:", find("1. Un dado")[1])
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-construir.png")
tap("Inicio")
tap("Ajustes")
tap("Actualizar catálogo")
# Consulta real y gratuita al catálogo público de OpenUncensored.
print("Catálogo real:", find("~Catálogo actualizado|\\d+ disponibles", 40)[1])
print("Modelo automático:", [n.get("text") for n in nodes() if re.search("GLM|DeepSeek|Qwen|Automático|flash", n.get("text", ""))])
adb("shell", "screencap", "-p", "/sdcard/nexus-shots/final-catalogo.png")
crash = adb("logcat", "-d", "-b", "crash")
if "com.nexus.os" in crash:
    print(crash[:4000])
    sys.exit("FINAL FALLO: la aplicación se cerró")
print("FINAL OK")
