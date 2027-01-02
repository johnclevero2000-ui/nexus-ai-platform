# Motor Hermes Agent para NEXUS. Lo ejecuta Termux; los datos llegan como argumentos, nunca dentro de este texto.
# Uso: motor.sh instalar|iniciar|parar|estado|quitar COMMIT VERSION
#      motor.sh orden|salida|cortar NUMERO …  ·  procesos  ·  matar PID  ·  herramienta DATOS  ·  paquetes NOMBRE…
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
  dentro /bin/sh -c 'command -v git >/dev/null && command -v python3 >/dev/null || { export DEBIAN_FRONTEND=noninteractive; apt-get update -q && apt-get install -y -q --no-install-recommends git ca-certificates python3 curl tzdata; }'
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

# La terminal y las herramientas propias no ven la carpeta de Hermes: ni su memoria, ni sus ajustes, ni su clave local.
suelto() { proot-distro login $N --isolated --bind "$D/trabajo:/root/trabajo" -- "$@"; }
numero() { case "$1" in ''|*[!0-9]*) echo "Número no válido"; exit 2 ;; esac; }

orden() {
  numero "$1"; mkdir -p terminal; find terminal -type f -mtime +1 -delete 2>/dev/null; T="terminal/$1"; rm -f "$T".*; cat > "$T.sh"
  nohup setsid proot-distro login $N --isolated --bind "$D/trabajo:/root/trabajo" --bind "$D/terminal:/root/.terminal" -- /bin/bash -c '
    F="/root/.terminal/$1"; trap "R=\$?; pwd > $F.cwd; echo \$R > $F.fin" EXIT; export HOME=/root TERM=dumb LANG=C.UTF-8 PYTHONUNBUFFERED=1
    cd "$2" 2>/dev/null || cd /root/trabajo; . "$F.sh"' nexus "$1" "$2" > "$T.log" 2>&1 < /dev/null &
  echo $! > "$T.pid"; echo en-marcha
}
salida() {
  numero "$1"; numero "$2"; T="terminal/$1"; V=no; P=$(cat "$T.pid" 2>/dev/null) && kill -0 "$P" 2>/dev/null && V=si
  printf '%s\n%s\n%s\n' "$V" "$(cat "$T.fin" 2>/dev/null)" "$(cat "$T.cwd" 2>/dev/null)"; tail -c "+$2" "$T.log" 2>/dev/null | head -c 24000 | base64 -w0
}
cortar() { numero "$1"; P=$(cat "terminal/$1.pid" 2>/dev/null) || exit 0; kill -TERM -- "-$P" 2>/dev/null; sleep 1; kill -KILL -- "-$P" 2>/dev/null; echo cortado; }

case "$ACCION" in
  orden) orden "$2" "$3" ;;
  salida) salida "$2" "$3" ;;
  cortar) cortar "$2" ;;
  procesos) ps -A -o pid,etime,rss,args 2>/dev/null | tail -n +2 | grep -v 'motor.sh procesos\|ps -A -o\|cut -c\|tail -n' | cut -c 1-300 ;;
  matar) numero "$2"; kill -TERM "$2" 2>/dev/null; echo hecho ;;
  herramienta) suelto /bin/bash -c 'cd /root/trabajo; export LANG=C.UTF-8; exec timeout 120 /usr/bin/python3 -I - "$1"' nexus "$2" ;;
  paquetes) shift; suelto /bin/sh -c 'export DEBIAN_FRONTEND=noninteractive; apt-get update -q >/dev/null && apt-get install -y -q --no-install-recommends "$@" 2>&1 | tail -n 3' nexus "$@" ;;
  instalar) instalar ;;
  iniciar) iniciar ;;
  parar) parar ;;
  quitar) parar; proot-distro remove $N; rm -rf "$D/hermes/tools" "$D/hermes/installs" "$D/hermes/cache" "$D/version" "$D/estado" "$D/etapa"; echo quitado ;;
  *) printf 'estado=%s\netapa=%s\nversion=%s\nvivo=%s\n' "$(cat estado 2>/dev/null)" "$(cat etapa 2>/dev/null)" "$(cat version 2>/dev/null)" "$(vivo && echo si || echo no)" ;;
esac
