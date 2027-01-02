#!/data/data/com.termux/files/usr/bin/bash
# Instala el motor Hermes Agent original, fijado a un commit, dentro de un Debian propio de NEXUS (proot, sin root ni Docker).
set -eu
COMMIT=2973acab88a1580343b65a9811748f0c3e14840f
D="$HOME/.nexus-core"; mkdir -p "$D/hermes"; cd "$D"
etapa() { printf '%s\n' "$1" > "$D/etapa"; printf '== %s\n' "$1"; }
trap 'printf "error: %s\n" "$(cat "$D/etapa")" > "$D/estado"' ERR
echo instalando > "$D/estado"
etapa "1/4 Preparando Termux"
command -v proot-distro >/dev/null || { apt-get update -y; apt-get install -y -o Dpkg::Options::=--force-confold proot-distro; }
etapa "2/4 Descargando Debian"
proot-distro --version 2>/dev/null || true
if ! proot-distro login nexus-core -- true 2>/dev/null; then proot-distro install --help | head -40; proot-distro install debian --override-alias nexus-core 2>&1 || proot-distro install --name nexus-core debian 2>&1; fi
etapa "3/4 Instalando herramientas"
proot-distro login nexus-core -- /bin/sh -c 'command -v git >/dev/null && command -v python3 >/dev/null || { export DEBIAN_FRONTEND=noninteractive; apt-get update -q && apt-get install -y -q --no-install-recommends git ca-certificates python3; }'
etapa "4/4 Instalando Hermes Agent"
proot-distro login nexus-core --bind "$D/hermes:/root/.hermes" -- /bin/bash -ec '
C='"$COMMIT"'; S=/opt/hermes; export HERMES_HOME=/root/.hermes UV_NO_CONFIG=1 UV_LINK_MODE=copy
[ "$(git -C $S rev-parse HEAD 2>/dev/null)" = $C ] || { rm -rf $S; git init -q $S; cd $S; git remote add origin https://github.com/NousResearch/hermes-agent.git
git sparse-checkout set --no-cone "/*" "!/apps/" "!/tests/" "!/tests-js/" "!/contributors/" "!/website/" "!/plugin-catalog/" "!/optional-skills/" "!/evals/" "!/assets/"
git fetch -q --depth 1 --filter=blob:none origin $C; git checkout -q FETCH_HEAD; }
[ "$(git -C $S rev-parse HEAD)" = $C ]; cd $S; touch $HERMES_HOME/.no-bundled-skills
python3 -m pm.cli install uv python ripgrep --extra mcp; rm -rf $HERMES_HOME/cache/uv
PY=$(ls -d $HERMES_HOME/tools/python-*/bin/python3.14 | head -1); $PY hermes --version'
echo "$COMMIT" > "$D/version"; echo listo > "$D/estado"; etapa "Listo"; du -sh "$D" || true
