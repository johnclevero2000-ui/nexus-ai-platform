# Motor Hermes Agent para NEXUS. Lo ejecuta Termux; los datos llegan como argumentos, nunca dentro de este texto.
# Uso: motor.sh instalar|iniciar|parar|estado|quitar COMMIT VERSION
set -u
D="$HOME/.nexus-core"; N=nexus-core; mkdir -p "$D/hermes" "$D/trabajo"; chmod 700 "$D"; cd "$D" || exit 1
ACCION="${1:-estado}"; COMMIT="${2:-}"; VERSION="${3:-}"
etapa() { printf '%s\n' "$1" > etapa; printf '== %s\n' "$1"; }
dentro() { proot-distro login $N --isolated --bind "$D/hermes:/root/.hermes" --bind "$D/trabajo:/root/trabajo" -- "$@"; }
vivo() { P=$(cat motor.pid 2>/dev/null) && [ -n "$P" ] && kill -0 "$P" 2>/dev/null; }

instalar() {
  set -e; trap 'printf "error\n" > estado' EXIT
  echo instalando > estado
  L=$(df -Pk "$HOME" | awk 'NR==2 {print int($4/1024)}'); [ "$L" -ge 2500 ] || { echo "Hacen falta unos 2,5 GB libres y quedan $L MB"; exit 1; }
  etapa "1 de 4 · Preparando Termux"
  command -v proot-distro >/dev/null || { apt-get update -y; apt-get install -y -o Dpkg::Options::=--force-confold proot-distro; }
  etapa "2 de 4 · Descargando Debian"
  proot-distro login $N -- true 2>/dev/null || { proot-distro remove $N 2>/dev/null || true; proot-distro install --name $N debian:13-slim; }
  etapa "3 de 4 · Instalando herramientas"
  dentro /bin/sh -c 'command -v git >/dev/null && command -v python3 >/dev/null || { export DEBIAN_FRONTEND=noninteractive; apt-get update -q && apt-get install -y -q --no-install-recommends git ca-certificates python3 curl; }'
  etapa "4 de 4 · Instalando Hermes Agent"
  dentro /bin/bash -ec '
    C="$1"; V="$2"; S=/opt/nexus-hermes; export HERMES_HOME=/root/.hermes UV_NO_CONFIG=1
    if [ "$(git -C $S rev-parse HEAD 2>/dev/null)" != "$C" ]; then
      rm -rf $S.nuevo; git init -q $S.nuevo; cd $S.nuevo; git remote add origin https://github.com/NousResearch/hermes-agent.git
      git sparse-checkout set --no-cone "/*" "!/apps/" "!/tests/" "!/tests-js/" "!/contributors/" "!/website/" "!/plugin-catalog/" "!/optional-skills/" "!/evals/" "!/assets/"
      git fetch -q --depth 1 --filter=blob:none origin "refs/tags/v$V:refs/tags/v$V"; git checkout -q "v$V"
      [ "$(git rev-parse HEAD)" = "$C" ] || { echo "El código descargado no es el esperado"; exit 1; }
      cd /; rm -rf $S; mv $S.nuevo $S
    fi
    cd $S; touch $HERMES_HOME/.no-bundled-skills
    python3 -m pm.cli install uv python ripgrep --extra mcp
    rm -rf $HERMES_HOME/cache/uv
    PY=$(ls -d $HERMES_HOME/tools/python-*/bin/python3.14 | tail -n 1); "$PY" hermes --version' nexus "$COMMIT" "$VERSION"
  printf '%s\n' "$COMMIT" > version; trap - EXIT; echo listo > estado; etapa "Listo"
}

iniciar() {
  [ -f version ] || { echo "El motor no está instalado"; exit 1; }
  vivo && { echo vivo; exit 0; }
  command -v termux-wake-lock >/dev/null && termux-wake-lock
  rm -f hermes/gateway.pid
  nohup setsid proot-distro login $N --isolated --bind "$D/hermes:/root/.hermes" --bind "$D/trabajo:/root/trabajo" -- /bin/bash -c '
    export HERMES_HOME=/root/.hermes; set -a; . /root/.hermes/.env; set +a; cd /opt/nexus-hermes
    exec "$(ls -d /root/.hermes/tools/python-*/bin/python3.14 | tail -n 1)" hermes gateway run' > motor.log 2>&1 &
  echo $! > motor.pid; echo iniciado
}

parar() {
  P=$(cat motor.pid 2>/dev/null || true); G=$(grep -o '"pid": *[0-9]*' hermes/gateway.pid 2>/dev/null | grep -o '[0-9]*' | head -n 1)
  [ -n "$G" ] && kill -TERM "$G" 2>/dev/null
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12; do vivo || break; sleep 1; done
  if vivo; then kill -KILL -- "-$P" 2>/dev/null || kill -KILL "$P" 2>/dev/null; fi
  rm -f motor.pid; command -v termux-wake-unlock >/dev/null && termux-wake-unlock; echo parado
}

case "$ACCION" in
  instalar) instalar ;;
  iniciar) iniciar ;;
  parar) parar ;;
  quitar) parar; proot-distro remove $N; rm -rf "$D/hermes/tools" "$D/hermes/installs" "$D/hermes/cache" "$D/version" "$D/estado" "$D/etapa"; echo quitado ;;
  *) printf 'estado=%s\netapa=%s\nversion=%s\nvivo=%s\n' "$(cat estado 2>/dev/null)" "$(cat etapa 2>/dev/null)" "$(cat version 2>/dev/null)" "$(vivo && echo si || echo no)" ;;
esac
