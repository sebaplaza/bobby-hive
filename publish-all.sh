#!/bin/sh
# Upload one Modrinth version per Minecraft group (1.21.x, then 26.x).
# Needs MODRINTH_TOKEN (a Modrinth personal access token with the "Create versions", "Read versions" and "Write versions" scopes), curl and jq.
# 26.x needs Java 25: set JAVA25_HOME if it is not in /usr/lib/jvm/java-25-openjdk.
set -e
cd "$(dirname "$0")"
[ -n "$MODRINTH_TOKEN" ] || { echo "Set MODRINTH_TOKEN first" >&2; exit 1; }
for f in versions/*.properties; do
    mc=$(basename "$f" .properties)
    echo "== Minecraft $mc"
    ./gradlew modrinth -Pmc="$mc" --console=plain -q
done
for f in mc26/versions/*.properties; do
    mc=$(basename "$f" .properties)
    echo "== Minecraft $mc"
    (cd mc26 && JAVA_HOME="${JAVA25_HOME:-/usr/lib/jvm/java-25-openjdk}" ./gradlew modrinth -Pmc="$mc" --console=plain -q)
done

# Minotaur cannot set the environment, and Modrinth does not always detect it: mark every version client-only.
api=https://api.modrinth.com/v3
curl -sSf -H "Authorization: $MODRINTH_TOKEN" "$api/project/bobby-hive/version" \
    | jq -r '.[] | select(.environment != "client_only") | .id' \
    | while read -r id; do
        curl -sSf -X PATCH -H "Authorization: $MODRINTH_TOKEN" -H 'Content-Type: application/json' \
            -d '{"environment":"client_only"}' "$api/version/$id"
        echo "Version $id: environment set to client_only"
    done
