#!/usr/bin/env bash
# Runs BetFaces on two GlassFish Embedded processes, to show that no request depends on the node.
#   scripts/glassfish.sh setup | start | stop
# Needs JDK 21+, curl, python3 and a built target/betfaces.war.
set -euo pipefail
cd "$(dirname "$0")/.."

version() { sed -n "s:.*<$1>\(.*\)</$1>.*:\1:p" pom.xml | head -1; }
GF_VERSION=$(version glassfish.version)
MOJARRA=$(version mojarra.version)
HOME_DIR=${GLASSFISH_DIR:-$PWD/.glassfish}
CENTRAL=https://repo1.maven.org/maven2
SNAPSHOTS=https://central.sonatype.com/repository/maven-snapshots
ARTIFACT=org/glassfish/main/extras/glassfish-embedded-web

setup() {
    mkdir -p "$HOME_DIR"
    local base=$CENTRAL/$ARTIFACT/$GF_VERSION file=$GF_VERSION
    if [[ $GF_VERSION == *-SNAPSHOT ]]; then
        base=$SNAPSHOTS/$ARTIFACT/$GF_VERSION
        file=$(curl -fsS "$base/maven-metadata.xml" | python3 -I -c '
import sys, xml.etree.ElementTree as E
print(next(s.findtext("value") for s in E.parse(sys.stdin).getroot().iter("snapshotVersion")
           if s.findtext("extension") == "jar" and not s.findtext("classifier")))')
    fi
    echo "GlassFish Embedded $file, Mojarra $MOJARRA"
    curl -fsS -o "$HOME_DIR/glassfish.jar" "$base/glassfish-embedded-web-$file.jar"
    curl -fsS -o "$HOME_DIR/mojarra.jar" "$CENTRAL/org/glassfish/jakarta.faces/$MOJARRA/jakarta.faces-$MOJARRA.jar"
    python3 -I scripts/swap-mojarra.py "$HOME_DIR/glassfish.jar" "$HOME_DIR/mojarra.jar"
}

start() {
    export BETFACES_SECRET=${BETFACES_SECRET:-$(head -c 48 /dev/urandom | base64 | tr -d '\n')}
    local port
    for port in 8080 9080; do
        # The last -Xmx counts, so one in JAVA_OPTS wins too.
        # shellcheck disable=SC2086
        nohup java "-Xmx${BETFACES_HEAP:-1g}" ${JAVA_OPTS:-} -jar "$HOME_DIR/glassfish.jar" --port=$port target/betfaces.war \
            >"$HOME_DIR/node-$port.log" 2>&1 &
        echo $! >"$HOME_DIR/node-$port.pid"
    done
    for port in 8080 9080; do
        curl -fsS --retry 60 --retry-delay 2 --retry-all-errors -o /dev/null "http://localhost:$port/" \
            || { echo "node on $port did not start, see $HOME_DIR/node-$port.log" >&2; return 1; }
        echo "http://localhost:$port/"
    done
}

stop() {
    local pid
    for pid in "$HOME_DIR"/node-*.pid; do
        [[ -f $pid ]] || continue
        kill "$(cat "$pid")" 2>/dev/null || true
        rm -f "$pid"
    done
}

case ${1:-} in
    setup) setup ;;
    start) start ;;
    stop) stop ;;
    *) echo "usage: $0 setup|start|stop" >&2; exit 2 ;;
esac
