#!/usr/bin/env bash
# Prueba crear-firma.sh con un GitHub simulado. No usa la red ni credenciales.
set -uo pipefail
aqui=$(cd "$(dirname "$0")" && pwd); t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
mkdir "$t/bin"; fallos=0
cat > "$t/bin/gh" <<'G'
#!/usr/bin/env bash
echo "$*" >> "$FAKE/llamadas"
case "$1 $2" in
  "auth status") [ ! -e "$FAKE/sin-sesion" ] ;;
  "secret list") [ ! -e "$FAKE/sin-red" ] || exit 1; ls "$FAKE/secrets" ;;
  "secret set") if [ "$3" = NEXUS_KEYSTORE_BASE64 ] && [ -e "$FAKE/corte" ]; then cat >/dev/null; exit 1; fi; cat > "$FAKE/secrets/$3" ;;
  *) exit 9 ;;
esac
G
chmod +x "$t/bin/gh"
caso() { export FAKE=$t/$1; mkdir -p "$FAKE/secrets" "$FAKE/descargas"; export NEXUS_DIR=$FAKE/firma NEXUS_DESCARGAS=$FAKE/descargas; }
ejecutar() { printf '%s\n%s\n' "${2:-frase larga de prueba}" "${3:-${2:-frase larga de prueba}}" | PATH="$t/bin:$PATH" bash "$aqui/crear-firma.sh" $1 > "$FAKE/salida" 2>&1; }
ok() { if eval "$2"; then echo "OK    $1"; else echo "FALLO $1"; sed 's/^/      /' "$FAKE/salida"; fallos=$((fallos + 1)); fi; }
sin_subir='! grep -q "secret set" "$FAKE/llamadas"'

caso normal; echo web > "$FAKE/secrets/SUPABASE_SERVICE_ROLE_KEY"; echo web > "$FAKE/secrets/AI_API_KEY"; ejecutar ""; r=$?
ok "crea y sube la firma" '[ $r = 0 ] && [ -s "$FAKE/secrets/NEXUS_KEYSTORE_BASE64" ] && [ -s "$FAKE/secrets/NEXUS_KEYSTORE_PASSWORD" ]'
ok "los Secrets de la web quedan intactos" '[ "$(cat "$FAKE/secrets/SUPABASE_SERVICE_ROLE_KEY" "$FAKE/secrets/AI_API_KEY" | sort -u)" = web ] && [ "$(ls "$FAKE/secrets" | wc -l)" = 4 ]'
ok "solo consulta y escribe los dos Secrets previstos" '! grep -vE "^(auth status|secret list|secret set NEXUS_KEYSTORE_(BASE64|PASSWORD)) " "$FAKE/llamadas"'
ok "no muestra claves ni contraseñas" '! grep -qF -e "$(cat "$FAKE/firma/clave.txt")" -e "frase larga" "$FAKE/salida" "$FAKE/llamadas" && ! grep -q "PRIVATE" "$FAKE/salida"'
ok "lo subido abre la misma firma" 'base64 -d < "$FAKE/secrets/NEXUS_KEYSTORE_BASE64" | cmp -s - "$FAKE/firma/nexus.jks"'
ok "en Descargas solo queda el respaldo cifrado" '[ "$(ls "$FAKE/descargas")" = nexus-firma-respaldo.p12 ]'
ok "el respaldo no abre con otra contraseña" '! keytool -list -keystore "$FAKE/descargas/nexus-firma-respaldo.p12" -storepass otra-contrasena >/dev/null 2>&1'
ok "el respaldo abre con la tuya y contiene la clave" 'keytool -list -keystore "$FAKE/descargas/nexus-firma-respaldo.p12" -storepass "frase larga de prueba" 2>/dev/null | grep -q PrivateKeyEntry'
ok "archivos privados y sin restos" '[ "$(stat -c %a "$FAKE/firma" "$FAKE/firma/nexus.jks" "$FAKE/firma/clave.txt" | tr "\n" " ")" = "700 600 600 " ] && [ "$(ls -A "$FAKE/firma" | wc -l)" = 2 ]'
antes=$(cat "$FAKE/secrets/"NEXUS* "$FAKE/firma/"* | sha256sum); ejecutar ""; r=$?
ok "la segunda vez se niega y no cambia nada" '[ $r = 1 ] && [ "$antes" = "$(cat "$FAKE/secrets/"NEXUS* "$FAKE/firma/"* | sha256sum)" ]'

caso solo-uno; echo x > "$FAKE/secrets/NEXUS_KEYSTORE_PASSWORD"; ejecutar ""; r=$?
ok "se niega si existe aunque sea uno de los dos" '[ $r = 1 ] && eval "$sin_subir" && [ ! -e "$FAKE/firma" ]'
caso sin-red; touch "$FAKE/sin-red"; ejecutar ""; r=$?
ok "si GitHub no responde, se detiene" '[ $r = 1 ] && eval "$sin_subir" && [ ! -e "$FAKE/firma" ]'
caso sin-sesion; touch "$FAKE/sin-sesion"; ejecutar ""; r=$?
ok "sin sesión se detiene" '[ $r = 1 ] && eval "$sin_subir"'
caso corta; ejecutar "" corta; r=$?
ok "rechaza una contraseña corta antes de subir" '[ $r = 1 ] && eval "$sin_subir"'
caso distinta; ejecutar "" "frase larga de prueba" "otra frase distinta"; r=$?
ok "rechaza contraseñas que no coinciden" '[ $r = 1 ] && eval "$sin_subir"'
caso incompleta; mkdir -p "$FAKE/firma"; echo algo > "$FAKE/firma/nexus.jks"; ejecutar ""; r=$?
ok "no pisa una firma incompleta" '[ $r = 1 ] && [ "$(cat "$FAKE/firma/nexus.jks")" = algo ]'
caso revisar; ejecutar --revisar; r=$?
ok "--revisar no cambia nada" '[ $r = 0 ] && eval "$sin_subir" && [ ! -e "$FAKE/firma" ] && [ -z "$(ls "$FAKE/descargas")" ]'
caso corte; touch "$FAKE/corte"; ejecutar ""; r=$?; huella=$(sha256sum < "$FAKE/firma/nexus.jks"); rm "$FAKE/corte"; ejecutar ""; r2=$?
ok "tras un corte continúa con la misma firma" '[ $r = 1 ] && [ $r2 = 0 ] && base64 -d < "$FAKE/secrets/NEXUS_KEYSTORE_BASE64" | sha256sum | grep -qF "$huella" && [ ! -e "$FAKE/firma/subida-pendiente" ]'
[ $fallos = 0 ] && echo "TODO OK" || { echo "$fallos fallos"; exit 1; }
