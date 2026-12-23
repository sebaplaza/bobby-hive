#!/bin/sh
# Build one jar per Minecraft group (1.21.x, then 26.x) into dist/.
# 26.x needs Java 25: set JAVA25_HOME if it is not in /usr/lib/jvm/java-25-openjdk.
set -e
cd "$(dirname "$0")"
mkdir -p dist
for f in versions/*.properties; do
    mc=$(basename "$f" .properties)
    echo "== Minecraft $mc"
    ./gradlew build -Pmc="$mc" --console=plain -q
    cp build/libs/bobbyhive-*+mc"$mc".jar dist/
done
for f in mc26/versions/*.properties; do
    mc=$(basename "$f" .properties)
    echo "== Minecraft $mc"
    (cd mc26 && JAVA_HOME="${JAVA25_HOME:-/usr/lib/jvm/java-25-openjdk}" ./gradlew build -Pmc="$mc" --console=plain -q)
    cp mc26/build/libs/bobbyhive-*+mc"$mc".jar dist/
done
ls dist
