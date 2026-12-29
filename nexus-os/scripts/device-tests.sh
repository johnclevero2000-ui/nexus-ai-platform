#!/usr/bin/env bash
# Ejecuta las pruebas instrumentadas en el dispositivo conectado y guarda informe, capturas y registro.
set -uo pipefail
out=device-report; mkdir -p "$out"
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w -r com.nexus.os.test/com.nexus.os.NexusTestRunner | tee "$out/resultado.txt"
adb pull /sdcard/nexus-shots "$out/" || true
# Copia reducida de cada captura en el registro, para revisarla sin descargar el artefacto.
python3 -m pip install -q pillow 2>/dev/null || python3 -m pip install -q --break-system-packages pillow || true
python3 scripts/print-shots.py "$out/nexus-shots" || true
adb logcat -d > "$out/logcat.txt"
grep -E 'NEXUS-TEST' "$out/logcat.txt" || true
# «am instrument» termina con 0 aunque falle una prueba: se mira el resumen.
grep -q '^OK (' "$out/resultado.txt"
