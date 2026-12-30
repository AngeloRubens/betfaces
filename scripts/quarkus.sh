#!/usr/bin/env bash
# Runs Quotaviva on two Quarkus processes (ports 8080 and 9080).
#   scripts/quarkus.sh setup | start | stop
set -euo pipefail
cd "$(dirname "$0")/.."

case ${1:-} in
    setup)
        mvn -B -ntp -f quarkus/pom.xml package
        ;;
    start)
        export QUOTAVIVA_SECRET=${QUOTAVIVA_SECRET:-$(head -c 48 /dev/urandom | base64 | tr -d '\n')}
        mkdir -p .quarkus
        for port in 8080 9080; do
            nohup java -Dquarkus.http.port=$port -jar quarkus/target/quarkus-app/quarkus-run.jar \
                >".quarkus/node-$port.log" 2>&1 &
            echo $! >".quarkus/node-$port.pid"
        done
        for port in 8080 9080; do
            curl -fsS --retry 30 --retry-delay 2 --retry-all-errors -o /dev/null "http://localhost:$port/" \
                || { cat ".quarkus/node-$port.log" >&2; exit 1; }
        done
        ;;
    stop)
        for pid in .quarkus/node-*.pid; do
            [[ -f $pid ]] || continue
            kill "$(cat "$pid")" 2>/dev/null || true
            rm -f "$pid"
        done
        ;;
    *) echo "usage: $0 setup|start|stop" >&2; exit 2 ;;
esac
