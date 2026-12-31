#!/usr/bin/env bash
# Runs BetFaces on two Open Liberty servers (ports 8080 and 9080).
#   scripts/liberty.sh setup | start | stop
set -euo pipefail
cd "$(dirname "$0")/.."
WLP=$PWD/target/liberty/wlp

case ${1:-} in
    setup)
        mvn -B -ntp -Pliberty -DskipTests package liberty:create liberty:install-feature liberty:deploy
        rm -rf "$WLP/usr/servers/betfaces2"
        cp -r "$WLP/usr/servers/betfaces" "$WLP/usr/servers/betfaces2"
        echo "http.port=9080" >>"$WLP/usr/servers/betfaces2/bootstrap.properties"
        ;;
    start)
        export BETFACES_SECRET=${BETFACES_SECRET:-$(head -c 48 /dev/urandom | base64 | tr -d '\n')}
        "$WLP/bin/server" start betfaces
        "$WLP/bin/server" start betfaces2
        mkdir -p .liberty
        for port in 8080 9080; do
            curl -fsS --retry 60 --retry-delay 2 --retry-all-errors -o /dev/null "http://localhost:$port/"
        done
        ;;
    stop)
        mkdir -p .liberty
        cp "$WLP/usr/servers/betfaces/logs/messages.log" .liberty/node-8080.log 2>/dev/null || true
        cp "$WLP/usr/servers/betfaces2/logs/messages.log" .liberty/node-9080.log 2>/dev/null || true
        "$WLP/bin/server" stop betfaces || true
        "$WLP/bin/server" stop betfaces2 || true
        ;;
    *) echo "usage: $0 setup|start|stop" >&2; exit 2 ;;
esac
