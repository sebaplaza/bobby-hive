#!/bin/sh
# Build one jar per Minecraft 1.21.x group into dist/.
set -e
cd "$(dirname "$0")"
mkdir -p dist
for f in versions/*.properties; do
    mc=$(basename "$f" .properties)
    echo "== Minecraft $mc"
    ./gradlew build -Pmc="$mc" --console=plain -q
    cp build/libs/bobbyhive-*+mc"$mc".jar dist/
done
ls dist
