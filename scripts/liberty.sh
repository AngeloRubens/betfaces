#!/usr/bin/env bash
# Runs Quotaviva on two Open Liberty servers (ports 8080 and 9080).
#   scripts/liberty.sh setup | start | stop
set -euo pipefail
cd "$(dirname "$0")/.."
WLP=$PWD/target/liberty/wlp

case ${1:-} in
    setup)
        mvn -B -ntp -Pliberty -DskipTests package liberty:create liberty:install-feature liberty:deploy
        rm -rf "$WLP/usr/servers/quotaviva2"
        cp -r "$WLP/usr/servers/quotaviva" "$WLP/usr/servers/quotaviva2"
        echo "http.port=9080" >>"$WLP/usr/servers/quotaviva2/bootstrap.properties"
        ;;
    start)
        export QUOTAVIVA_SECRET=${QUOTAVIVA_SECRET:-$(head -c 48 /dev/urandom | base64 | tr -d '\n')}
        "$WLP/bin/server" start quotaviva
        "$WLP/bin/server" start quotaviva2
        mkdir -p .liberty
        for port in 8080 9080; do
            curl -fsS --retry 60 --retry-delay 2 --retry-all-errors -o /dev/null "http://localhost:$port/"
        done
        ;;
    stop)
        mkdir -p .liberty
        cp "$WLP/usr/servers/quotaviva/logs/messages.log" .liberty/node-8080.log 2>/dev/null || true
        cp "$WLP/usr/servers/quotaviva2/logs/messages.log" .liberty/node-9080.log 2>/dev/null || true
        "$WLP/bin/server" stop quotaviva || true
        "$WLP/bin/server" stop quotaviva2 || true
        ;;
    *) echo "usage: $0 setup|start|stop" >&2; exit 2 ;;
esac
