#!/usr/bin/env bash
# Crea la firma permanente de NEXUS OS en tu teléfono (Termux) y la guarda en los Secrets de tu repositorio.
# La clave privada solo queda en tu teléfono y, cifrada, en GitHub. Este script no la muestra ni la sube al código.
#   bash crear-firma.sh            crea la firma y la guarda en GitHub
#   bash crear-firma.sh --local    solo crea los archivos, sin tocar GitHub (lo usan las pruebas)
set -euo pipefail
repo=${NEXUS_REPO:-johnclevero2000-ui/nexus-ai-platform}
dir=${NEXUS_DIR:-$HOME/nexus-firma}
modo=${1:-}

falta() { echo "Falta $1. Ejecuta: pkg install -y $2"; exit 1; }
command -v keytool >/dev/null || falta keytool openjdk-17
if [ "$modo" != --local ]; then
  command -v gh >/dev/null || falta gh gh
  gh auth status >/dev/null 2>&1 || { echo "Primero inicia sesión: gh auth login"; exit 1; }
  if gh secret list -R "$repo" | grep -q '^NEXUS_KEYSTORE_BASE64'; then
    echo "Tu repositorio ya tiene una firma. No la cambio: con otra, Android rechazaría las actualizaciones."
    exit 1
  fi
fi

umask 077
mkdir -p "$dir"
if [ -s "$dir/nexus.jks" ] && [ -s "$dir/clave.txt" ]; then
  echo "Uso la firma que ya existe en $dir"
else
  head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$dir/clave.txt"
  keytool -genkeypair -keystore "$dir/nexus.jks" -alias nexus -keyalg RSA -keysize 3072 -validity 12000 \
    -storepass:file "$dir/clave.txt" -keypass:file "$dir/clave.txt" -dname "CN=NEXUS OS" 2>/dev/null
fi
# Comprueba que se puede abrir antes de dar nada por hecho.
huella=$(keytool -list -v -keystore "$dir/nexus.jks" -alias nexus -storepass:file "$dir/clave.txt" 2>/dev/null | sed -n 's/.*SHA256: //p' | head -1)
[ -n "$huella" ] || { echo "La firma no se creó bien. Borra $dir y repite."; exit 1; }

if [ "$modo" != --local ]; then
  base64 < "$dir/nexus.jks" | tr -d '\n' | gh secret set NEXUS_KEYSTORE_BASE64 -R "$repo"
  gh secret set NEXUS_KEYSTORE_PASSWORD -R "$repo" < "$dir/clave.txt"
  echo "Listo: la firma está en los Secrets de $repo."
  if [ -d "$HOME/storage/downloads" ]; then
    mkdir -p "$HOME/storage/downloads/nexus-firma" && cp "$dir/nexus.jks" "$dir/clave.txt" "$HOME/storage/downloads/nexus-firma/"
    echo "Copia en Descargas/nexus-firma. Muévela a un lugar privado y bórrala de Descargas."
  fi
  echo "Guarda una copia de $dir. Sin ella y sin los Secrets no podrás actualizar la aplicación."
fi
echo "Huella SHA-256 de tu firma: $huella"
