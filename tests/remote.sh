#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
jar() { find "$cache/$1" -name "$2-*.jar" | sort -V | tail -1; }
classes=${JINGYU_CLASSES:-app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes}
cp="$classes:$(jar org.nanohttpd/nanohttpd nanohttpd):$(jar org.jetbrains.kotlin/kotlin-stdlib kotlin-stdlib):$(jar org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm kotlinx-coroutines-core-jvm)"
mkdir -p build/tests
: > build/tests/remote-url
javac -d build/tests -cp "$cp" tests/RemoteHarness.java
java -Xmx128m -cp "$cp:build/tests" RemoteHarness > build/tests/remote-url &
process=$!
trap 'kill "$process" 2>/dev/null || true' EXIT
for i in $(seq 600); do
  if [[ -s build/tests/remote-url ]]; then break; fi
  sleep .1
done
node tests/remote.cjs "$(cat build/tests/remote-url)"
