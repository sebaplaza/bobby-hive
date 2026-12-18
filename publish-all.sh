#!/bin/sh
# Upload one Modrinth version per Minecraft 1.21.x group.
# Needs MODRINTH_TOKEN (a Modrinth personal access token with the "Create versions" scope).
set -e
cd "$(dirname "$0")"
[ -n "$MODRINTH_TOKEN" ] || { echo "Set MODRINTH_TOKEN first" >&2; exit 1; }
for f in versions/*.properties; do
    mc=$(basename "$f" .properties)
    echo "== Minecraft $mc"
    ./gradlew modrinth -Pmc="$mc" --console=plain -q
done
