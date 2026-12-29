#!/usr/bin/env bash
# Crea la firma permanente de NEXUS OS en tu teléfono (Termux) y la guarda en los Secrets de tu repositorio.
#
#   bash firma.sh              crea la firma, hace el respaldo cifrado y la guarda en GitHub
#   bash firma.sh --revisar    solo comprueba; no crea ni cambia nada
#
# Solo escribe dos Secrets: NEXUS_KEYSTORE_BASE64 y NEXUS_KEYSTORE_PASSWORD. No lee ni toca ningún otro.
# Nunca muestra la clave ni las contraseñas, y ante cualquier duda se detiene sin cambiar nada.
set -euo pipefail
umask 077
export LC_ALL=C
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS

repo=${NEXUS_REPO:-johnclevero2000-ui/nexus-ai-platform}
dir=${NEXUS_DIR:-$HOME/nexus-firma}
descargas=${NEXUS_DESCARGAS:-$HOME/storage/downloads}
jks=$dir/nexus.jks clave=$dir/clave.txt pendiente=$dir/subida-pendiente respaldo=$dir/nexus-firma-respaldo.p12
modo=${1:-}

alto() { echo "ALTO: $1"; echo "No se cambió nada en GitHub."; exit 1; }
huella() { keytool -list -v -keystore "$1" -alias nexus -storepass:file "$2" 2>/dev/null | sed -n 's/.*SHA256: //p'; }

case $modo in ""|--revisar) ;; *) alto "opción desconocida: $modo" ;; esac
command -v keytool >/dev/null || alto "falta Java. Ejecuta: pkg install -y openjdk-17"
command -v gh >/dev/null || alto "falta gh. Ejecuta: pkg install -y gh"
gh auth status --hostname github.com >/dev/null 2>&1 || alto "no hay sesión de GitHub. Ejecuta: gh auth login"

# Si la consulta falla NO se supone que no hay firma: se detiene.
nombres=$(gh secret list -R "$repo" --json name --jq '.[].name' 2>/dev/null) || alto "no pude consultar los Secrets de $repo (conexión o permisos)"
existentes=0
for s in NEXUS_KEYSTORE_BASE64 NEXUS_KEYSTORE_PASSWORD; do
  while IFS= read -r n; do if [ "$n" = "$s" ]; then existentes=$((existentes + 1)); fi; done <<< "$nombres"
done
# «subida-pendiente» solo existe si ESTE teléfono empezó a subir ESTA firma y se cortó a la mitad.
if [ "$existentes" -gt 0 ] && [ ! -e "$pendiente" ]; then
  alto "el repositorio ya tiene una firma. Con otra distinta, Android rechazaría las actualizaciones"
fi
if [ -e "$jks" ] && [ ! -s "$clave" ] || [ -e "$clave" ] && [ ! -s "$jks" ]; then
  alto "en $dir hay una firma incompleta. No la toco: revísala tú"
fi

if [ "$modo" = --revisar ]; then
  echo "Repositorio: $repo"
  echo "Sesión de GitHub: correcta. Java: correcto."
  if [ "$existentes" -gt 0 ]; then echo "Hay una subida a medias de esta firma: se puede continuar."; else echo "No hay ninguna firma guardada: se puede crear."; fi
  if [ -s "$jks" ]; then echo "En este teléfono ya hay una firma creada: se reutilizará."; fi
  if [ -d "$descargas" ]; then echo "Descargas: accesible para el respaldo."; else echo "Descargas: sin permiso. Ejecuta antes: termux-setup-storage"; fi
  echo "Revisión terminada. No se cambió nada."
  exit 0
fi
[ -d "$descargas" ] || alto "no puedo guardar el respaldo en Descargas. Ejecuta antes: termux-setup-storage"

mkdir -p "$dir"; chmod 700 "$dir"
if [ ! -s "$jks" ]; then
  # Se crea aparte y se mueve al final: un corte no deja una firma a medias.
  tmp=$(mktemp -d "$dir/.nueva.XXXXXX")
  head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$tmp/clave.txt"
  keytool -genkeypair -keystore "$tmp/nexus.jks" -storetype PKCS12 -alias nexus -keyalg RSA -keysize 3072 -validity 12000 \
    -storepass:file "$tmp/clave.txt" -dname "CN=NEXUS OS" >/dev/null 2>&1 || { rm -rf "$tmp"; alto "Java no pudo crear la firma"; }
  mv "$tmp/clave.txt" "$clave"; mv "$tmp/nexus.jks" "$jks"; rmdir "$tmp"
fi
original=$(huella "$jks" "$clave") || true
[ -n "$original" ] || alto "la firma de $dir no se puede abrir"

# Respaldo cifrado con una contraseña que eliges tú, ANTES de subir nada.
echo "Elige una contraseña para el respaldo: 12 caracteres o más, sin tildes ni ñ."
echo "Al escribirla no se verá nada. Guárdala en tu gestor de contraseñas, no junto al archivo."
read -rsp "Contraseña: " una; echo
read -rsp "Repítela: " dos; echo
[ "$una" = "$dos" ] || alto "las contraseñas no coinciden"
[ "${#una}" -ge 12 ] || alto "la contraseña es demasiado corta"
case $una in *[!\ -~]*) alto "usa solo letras sin tilde, números y símbolos comunes" ;; esac
secreto=$(mktemp "$dir/.respaldo.XXXXXX"); trap 'rm -f "$secreto"' EXIT
printf '%s' "$una" > "$secreto"; unset una dos
rm -f "$respaldo"
keytool -importkeystore -srckeystore "$jks" -srcalias nexus -srcstorepass:file "$clave" \
  -destkeystore "$respaldo" -deststoretype PKCS12 -deststorepass:file "$secreto" -noprompt >/dev/null 2>&1 || alto "no se pudo crear el respaldo"
destino=$descargas/nexus-firma-respaldo.p12
if [ -e "$destino" ]; then destino=$descargas/nexus-firma-respaldo-$(date +%Y%m%d-%H%M%S).p12; fi
cp "$respaldo" "$destino" || alto "no se pudo copiar el respaldo a Descargas"
[ "$(huella "$destino" "$secreto")" = "$original" ] || alto "el respaldo no se pudo comprobar"
rm -f "$respaldo" "$secreto"
echo "Respaldo cifrado y comprobado: Descargas/$(basename "$destino")"

touch "$pendiente"
if ! { gh secret set NEXUS_KEYSTORE_PASSWORD -R "$repo" < "$clave" >/dev/null &&
       base64 < "$jks" | tr -d '\n' | gh secret set NEXUS_KEYSTORE_BASE64 -R "$repo" >/dev/null; }; then
  echo "La subida se cortó. Tu firma y su respaldo están a salvo: vuelve a ejecutar el mismo comando para continuar."
  exit 1
fi
rm -f "$pendiente"
echo "Listo: la firma está en los Secrets de $repo."
echo "Huella SHA-256 (es pública, puedes compartirla): $original"
