set -x; cp /nucleo/motor.sh $HOME/motor.sh; cd $HOME
time bash motor.sh instalar 2973acab88a1580343b65a9811748f0c3e14840f 1.1.3 2>&1 | tail -8
D=$HOME/.nexus-core; cp -r /nucleo/conf/. $D/hermes/; mv $D/hermes/env $D/hermes/.env; chmod 600 $D/hermes/.env
echo "--- segundo plano"; bash motor.sh iniciar; for i in $(seq 1 60); do sleep 1; curl -sf --noproxy '*' http://127.0.0.1:8742/health && break; done; echo " $i s"; bash motor.sh estado; ps -ef | head -20; cat $D/motor.log | tail -20; for f in $D/hermes/logs/*.log; do echo "## $f"; tail -n 12 $f | cut -c1-300; done; ps -eo rss,args | sort -n | tail -6 | cut -c1-120; bash motor.sh parar; sleep 1; bash motor.sh estado; ps -ef | grep -c "gateway run"
