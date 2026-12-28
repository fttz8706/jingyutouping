#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
jar() { find "$cache/$1" -name "$2-*.jar" | sort -V | tail -1; }
classes=${JINGYU_CLASSES:-app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes}
cp="$classes:$(jar org.nanohttpd/nanohttpd nanohttpd):$(jar org.jetbrains.kotlin/kotlin-stdlib kotlin-stdlib):$(jar org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm kotlinx-coroutines-core-jvm)"
mkdir -p build/tests
: > build/tests/url
javac -d build/tests -cp "$cp" tests/AlbumHarness.java tests/AlbumCycles.java
java -Xmx64m -cp "$cp:build/tests" AlbumCycles
java -Xmx128m -cp "$cp:build/tests" AlbumHarness > build/tests/url &
process=$!
trap 'kill "$process" 2>/dev/null || true' EXIT
for i in $(seq 600); do
  if [[ -s build/tests/url ]]; then break; fi
  sleep .1
done
node tests/album.cjs "$(cat build/tests/url)"
