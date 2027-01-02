set -x; cp /nucleo/motor.sh $HOME/motor.sh; cd $HOME
time bash motor.sh instalar 2973acab88a1580343b65a9811748f0c3e14840f 1.1.3 2>&1 | tail -8
D=$HOME/.nexus-core; cp -r /nucleo/conf/. $D/hermes/; mv $D/hermes/env $D/hermes/.env; chmod 600 $D/hermes/.env
set +x; ver() { bash motor.sh salida "$1" 1 | { read -r V; read -r F; read -r C; echo "vivo=$V fin=$F cwd=$C"; base64 -d; echo; }; }
echo "--- terminal"
printf 'mkdir -p web && cd web && echo uno; sleep 3; echo dos; no-existe\n' | bash motor.sh orden 1 /root/trabajo; sleep 2.5; ver 1; sleep 4; ver 1
printf 'pwd; ls -la /root; ls /root/.hermes\n' | bash motor.sh orden 2 /root/trabajo/web; sleep 2; ver 2
printf 'echo antes; sleep 300; echo despues\n' | bash motor.sh orden 3 /root/trabajo; sleep 2; bash motor.sh procesos; bash motor.sh cortar 3; ver 3; ps -ef | grep -c "sleep 300"
bash motor.sh orden '1;ls' x; echo "codigo $?"
echo "--- herramienta"
printf 'def herramienta(a, b):\n    return str(int(a)+int(b)) + " ñ"\nimport json as _j, sys as _s\n_r = herramienta(**_j.loads(_s.argv[1]))\nprint(_r)\n' | bash motor.sh herramienta '{"a":"2","b":"3; rm -rf /"}'; echo "codigo $?"
printf 'def herramienta(a, b):\n    return str(int(a)+int(b)) + " ñ"\nimport json as _j, sys as _s\n_r = herramienta(**_j.loads(_s.argv[1]))\nprint(_r)\n' | bash motor.sh herramienta '{"a":"2","b":"3"}'; echo "codigo $?"
bash motor.sh paquetes python3-yaml; echo 'import yaml; print(yaml.safe_load("a: 1"))' | bash motor.sh herramienta '{}'
echo "--- segundo plano"; bash motor.sh iniciar; for i in $(seq 1 60); do sleep 1; curl -sf --noproxy '*' http://127.0.0.1:8742/health && break; done; echo " $i s"; bash motor.sh estado; ps -ef | head -20; cat $D/motor.log | tail -20; for f in $D/hermes/logs/*.log; do echo "## $f"; tail -n 12 $f | cut -c1-300; done; ps -eo rss,args | sort -n | tail -6 | cut -c1-120; bash motor.sh parar; sleep 1; bash motor.sh estado; ps -ef | grep -c "gateway run"
