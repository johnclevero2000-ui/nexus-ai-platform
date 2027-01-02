#!/usr/bin/env bash
# Ejecuta las pruebas instrumentadas en el dispositivo conectado y guarda informe, capturas y registro.
set -uo pipefail
out=device-report; mkdir -p "$out"
# El emulador a veces tapa la pantalla con «System UI isn't responding». Va lo primero: no cierra los avisos ya abiertos.
# A cambio, Android cierra sin avisar una app lenta en su primer arranque; por eso Termux se vuelve a abrir en el bucle.
adb shell settings put global hide_error_dialogs 1
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

# Con [radar] en el commit solo se prueban las clases del radar: sirve para iterar, nunca para publicar.
SOLO=${SOLO:-}
# Clase que se prueba en otro emulador. Con SOLO no hace falta.
SIN=${SIN:-}; [ -n "$SOLO" ] && SIN=
# Termux auténtico, instalado después de NEXUS como lo haría cualquiera. Si no se puede descargar, su prueba se omite.
if [ "$SOLO" != com.nexus.os.RadarDeviceTest ] && gh release download -R termux/termux-app --pattern '*x86_64.apk' -D /tmp/termux; then
  adb install -r -g "$(ls /tmp/termux/*.apk | head -1)"
  # «ls» da por bueno un enlace roto: se comprueba que detrás haya un programa de verdad.
  termux_listo() { [ "$(adb shell run-as com.termux stat -L -c %F files/usr/bin/echo 2>/dev/null | tr -d '\r')" = "regular file" ]; }
  for intento in 1 2 3; do
    adb shell am start -W -n com.termux/.app.TermuxActivity
    for i in $(seq 1 75); do
      termux_listo && break
      [ $((i % 10)) -eq 0 ] && adb shell am start -n com.termux/.app.TermuxActivity
      sleep 2
    done
    # Después de desempaquetar, Termux configura sus paquetes. Cerrarlo a mitad lo deja estropeado.
    sleep 25
    termux_listo && break
    echo "Termux no quedó listo (intento $intento): se empieza de nuevo"
    adb shell pm clear com.termux
  done
  adb shell "run-as com.termux sh -c 'mkdir -p files/home/.termux; echo allow-external-apps=true > files/home/.termux/termux.properties'"
  adb shell run-as com.termux cat files/home/.termux/termux.properties
  adb shell am force-stop com.termux
fi
# Chrome sin su pantalla de bienvenida, para poder probar una habilidad en él desde el principio.
adb shell "echo 'chrome --disable-fre --no-first-run --no-default-browser-check' > /data/local/tmp/chrome-command-line"
adb shell am set-debug-app --persistent com.android.chrome
# Un aviso de «no responde» abierto durante el arranque sigue ahí y tapa las pantallas de prueba. Solo se cierran los de otras aplicaciones.
for i in $(seq 1 10); do
  p=$(adb shell dumpsys window windows | grep -oE 'Application Not Responding: [A-Za-z0-9._]+' | head -1 | awk '{print $NF}')
  [ -z "$p" ] || [ "$p" = com.nexus.os ] && break
  echo "Aviso de «no responde» de $p: se cierra"; adb shell am force-stop "$p"; sleep 4
done
adb logcat -c
# Si el emulador se queda colgado se corta aquí, para que quede el registro en vez de agotar el tiempo del servidor.
# Permiso de solo lectura del propio servidor de pruebas: hace falta para bajar una APK compilada en GitHub. Caduca al terminar.
LECTURA=(-e github_lectura "${GH_TOKEN:-}")
# En vivo, por si el emulador muere: entonces el registro de dentro se pierde con él.
adb logcat -v time > "$out/en-vivo.txt" 2>/dev/null & vivo=$!
timeout 6600 adb shell am instrument --no-hidden-api-checks -w -r "${LECTURA[@]}" ${SOLO:+-e class "$SOLO"} ${SIN:+-e notClass "$SIN"} com.nexus.os.test/com.nexus.os.NexusTestRunner | tee "$out/resultado.txt"
kill $vivo 2>/dev/null || true
if ! timeout 20 adb shell true 2>/dev/null; then
  echo "EMULADOR CAÍDO. Lo último que dijo:"; grep -vE 'GoogleInput|Finsky|GmsC|chatty' "$out/en-vivo.txt" | tail -150; free -m; sudo dmesg 2>/dev/null | tail -15; exit 1
fi
# Con el emulador cargado, alguna prueba falla por un instante. Hasta tres se repiten una sola vez, a la vista: lo que falle dos veces cuenta como fallo.
fallidas=$(python3 - "$out/resultado.txt" <<'P'
import re, sys
c = t = ""
for l in open(sys.argv[1], errors="replace"):
    if m := re.match(r"INSTRUMENTATION_STATUS: (class|test)=(\S+)", l): c, t = (m[2], t) if m[1] == "class" else (c, m[2])
    elif re.match(r"INSTRUMENTATION_STATUS_CODE: -[12]\b", l): print(f"{c}#{t}")
P
)
if [ -n "$fallidas" ] && [ "$(echo "$fallidas" | wc -l)" -le 3 ]; then
  echo "SEGUNDO INTENTO de: $(echo $fallidas)"
  adb shell am instrument --no-hidden-api-checks -w -r "${LECTURA[@]}" -e class "$(echo "$fallidas" | paste -sd,)" com.nexus.os.test/com.nexus.os.NexusTestRunner | tee "$out/resultado2.txt"
  grep -q '^OK (' "$out/resultado2.txt" && { echo "SEGUNDO INTENTO bien"; mv "$out/resultado.txt" "$out/resultado-primero.txt"; cp "$out/resultado2.txt" "$out/resultado.txt"; }
fi
# Se guarda ahora: el reinicio del final borra el registro.
adb logcat -d > "$out/logcat.txt"
grep -E 'NEXUS-TEST|NEXUS-DEMO| NEXUS  *:|FATAL|System.out: PROVEEDOR' "$out/logcat.txt" || true
# Un cierre sin excepción de Kotlin deja su rastro aquí: fallo nativo o falta de memoria.
grep -E 'Fatal signal|F/DEBUG|F DEBUG|F/libc|F/chromium|F chromium|Process com\.nexus\.os.*(died|killed)|[kK]illing .*com\.nexus\.os|lowmemorykiller.*nexus|Force stopping com\.nexus\.os' "$out/logcat.txt" | head -80 || true
# Con los avisos ocultos, un bloqueo de NEXUS pasaría sin verse: aquí cuenta como fallo.
if grep -E 'ANR in com\.nexus\.os( |$)' "$out/logcat.txt"; then echo "BLOQUEO de NEXUS durante las pruebas"; bloqueo=1; fi
# Un fallo de fondo ya no cierra la aplicación, pero sigue siendo un fallo: aquí no se deja pasar. El de la prueba w09 es a propósito.
if grep -A3 'NEXUS-FALLO' "$out/logcat.txt" | grep -v 'fallo de prueba' | grep -E 'Exception|Error'; then echo "FALLO DE FONDO durante las pruebas"; bloqueo=1; fi
# Un cierre corta la tanda y deja pruebas sin correr: repetir solo la que falló lo escondería.
if grep -l 'Process crashed' "$out"/resultado*.txt; then echo "BLOQUEO: NEXUS se cerró durante las pruebas"; bloqueo=1; fi

if [ -n "$SOLO" ]; then
  adb pull /sdcard/nexus-shots "$out/" || true
  python3 -m pip install -q pillow 2>/dev/null || python3 -m pip install -q --break-system-packages pillow || true
  python3 scripts/print-shots.py "$out/nexus-shots" || true
  [ -z "${bloqueo:-}" ] && grep -q '^OK (' "$out/resultado.txt" || exit 1
  [ -n "${HUMO:-}" ] || exit 0
fi

# La misma APK optimizada que se entrega: R8 puede romper cosas que la variante de pruebas no muestra.
adb uninstall com.nexus.os.test; adb uninstall com.nexus.os
adb install -g app/build/outputs/apk/release/app-release.apk
python3 scripts/release-smoke.py | tee "$out/version-final.txt"

# Un recordatorio tiene que seguir programado después de reiniciar el teléfono.
alarmas() { adb shell dumpsys alarm | grep -c 'automation.ReminderReceiver'; }
radar() { adb shell dumpsys jobscheduler | grep -c 'JOB.*com.nexus.os/androidx.work'; }
echo "REINICIO trabajos en segundo plano antes: $(radar)"
echo "REINICIO alarmas antes: $(alarmas)"
adb reboot; adb wait-for-device
for _ in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done
for _ in $(seq 1 45); do
  n=$(alarmas); [ "${n:-0}" -gt 0 ] && break; sleep 2
done
r=$(radar); echo "REINICIO trabajos en segundo plano después: $r"
if [ "${n:-0}" -gt 0 ] && [ "${r:-0}" -gt 0 ]; then echo "REINICIO OK"; else echo "REINICIO FALLO"; fi | tee "$out/reinicio.txt"

adb pull /sdcard/nexus-shots "$out/" || true
# Copia reducida de cada captura en el registro, para revisarla sin descargar el artefacto.
python3 -m pip install -q pillow 2>/dev/null || python3 -m pip install -q --break-system-packages pillow || true
python3 scripts/print-shots.py "$out/nexus-shots" || true
# «am instrument» termina con 0 aunque falle una prueba: se mira el resumen.
[ -z "${bloqueo:-}" ] && grep -q '^OK (' "$out/resultado.txt" && grep -q '^FINAL OK' "$out/version-final.txt" && grep -q '^REINICIO OK' "$out/reinicio.txt"
