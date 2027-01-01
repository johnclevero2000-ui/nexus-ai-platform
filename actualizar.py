import re, subprocess, sys, time
import xml.etree.ElementTree as ET
def adb(*a): 
    r = subprocess.run(["adb", *a], capture_output=True, text=True); return r.stdout + r.stderr
def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    try: return list(ET.fromstring(subprocess.run(["adb", "exec-out", "cat", "/sdcard/ui.xml"], capture_output=True, text=True).stdout).iter("node"))
    except ET.ParseError: return []
def find(t, s=30):
    end = time.time() + s
    while time.time() < end:
        all = nodes()
        for n in all:
            if n.get("text") == "Close app": a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds"))); adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2)); time.sleep(3); adb("shell", "am", "start", "-n", "com.nexus.os/.MainActivity")
            for v in (n.get("text", ""), n.get("content-desc", "")):
                if v == t or t.startswith("~") and re.search(t[1:], v): return n, v
        time.sleep(1)
    print("VISIBLE", [n.get("text") for n in nodes() if n.get("text")]); sys.exit(f"ACTUALIZAR FALLO: no apareció {t}")
def tap(t):
    a, b, c, d = map(int, re.findall(r"\d+", find(t)[0].get("bounds"))); adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2)); time.sleep(1)
def ver(): return re.findall(r"versionCode=\d+|versionName=\S+|firstInstallTime=.*", adb("shell", "dumpsys", "package", "com.nexus.os"))
def say(t, answer):
    tap("Escribe o habla"); adb("shell", "input", "text", t); time.sleep(1); tap("Enviar"); print("RESPUESTA", find(answer)[1])
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
for p in {i.split("/")[0] for i in adb("shell", "ime", "list", "-s").split()}: adb("shell", "pm", "disable-user", "--user", "0", p)
time.sleep(40)
print("INSTALAR", adb("install", "-g", "vieja.apk").strip()); print("ANTES", ver())
adb("shell", "am", "start", "-W", "-n", "com.nexus.os/.MainActivity"); find("¿Qué hacemos?", 60)
say("recuerdame%sregar%sen%s5%shoras", "~^Te recordaré"); say("que%shora%ses", "~^Son las")
print("ACTUALIZA", adb("install", "-r", "nueva.apk").strip()); print("DESPUES", ver())
adb("logcat", "-c"); adb("shell", "am", "start", "-W", "-n", "com.nexus.os/.MainActivity"); find("¿Qué hacemos hoy?", 60)
def more(t): tap("Más"); time.sleep(1); tap(t)
more("Historial"); print("HISTORIAL", find("~(?i)regar")[1]); more("Rutinas")
for i in range(6):
    if any(re.search("(?i)regar", n.get("text", "")) for n in nodes()): break
    adb("shell", "input", "swipe", "500", "1500", "500", "900", "300"); time.sleep(1)
print("RECORDATORIO", find("~(?i)regar")[1]); tap("Code"); print("CODE", find("~(?i)proyecto")[1])
more("Agentes"); tap("Especialistas"); print("AGENTS", find("~de 42$")[1]); more("Consumo"); print("CONSUMO", find("Este mes")[1])
print("ALARMA", adb("shell", "dumpsys", "alarm").count("automation.ReminderReceiver"))
if "com.nexus.os" in adb("logcat", "-d", "-b", "crash"): sys.exit("ACTUALIZAR FALLO: se cerró")
print("ACTUALIZAR OK")
# Un vídeo corto con las animaciones de Android encendidas.
for k in ("animator_duration_scale", "transition_animation_scale", "window_animation_scale"): adb("shell", "settings", "put", "global", k, "1")
adb("shell", "am", "force-stop", "com.nexus.os"); adb("shell", "am", "start", "-W", "-n", "com.nexus.os/.MainActivity"); find("¿Qué hacemos hoy?", 60)
rec = subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", "24", "--size", "720x1600", "/sdcard/clip.mp4"]); time.sleep(8)
for x in ("Radar", "Code", "Ajustes", "Más"): tap(x); time.sleep(1)
rec.wait(); print("VIDEO", adb("pull", "/sdcard/clip.mp4", "clip.mp4").strip())
