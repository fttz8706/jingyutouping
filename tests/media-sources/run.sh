#!/usr/bin/env bash
# Jingyu Cast · GPL-3.0
set -euo pipefail
cd "$(dirname "$0")/../.."
src=tests/media-sources
out=build/n28
mkdir -p "$out/lib" "$out/classes"
cp=
while read -r digest artifact; do
    jar="$out/lib/${artifact##*/}"
    if [[ ! -f "$jar" ]]; then
        curl -fsS --max-time 90 "https://repo.maven.apache.org/maven2/$artifact" -o "$jar.part"
        echo "$digest  $jar.part" | sha256sum -c -
        mv "$jar.part" "$jar"
    fi
    echo "$digest  $jar" | sha256sum -c - >/dev/null
    cp="${cp:+$cp:}$jar"
done < "$src/jars.sha256"
javac --release 17 -encoding UTF-8 -cp "$cp" -d "$out/classes" "$src"/MediaProbe.java
python3 "$src/fixture.py" "$out/classes:$cp"
