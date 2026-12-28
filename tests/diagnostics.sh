#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
jar() { find "$cache/$1" -name "$2-*.jar" | sort -V | tail -1; }
variant=${VARIANT:-release}
case "$variant" in
  debug) task=compileDebugKotlin ;;
  release) task=compileReleaseKotlin ;;
  *) exit 2 ;;
esac
classes=${JINGYU_CLASSES:-app/build/intermediates/built_in_kotlinc/$variant/$task/classes}
cp="$classes:$(jar org.nanohttpd/nanohttpd nanohttpd):$(jar org.jetbrains.kotlin/kotlin-stdlib kotlin-stdlib):$(jar org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm kotlinx-coroutines-core-jvm)"
mkdir -p build/tests
javac -d build/tests -cp "$cp" tests/DiagnosticsHarness.java tests/DeviceCycles.java
java -Xmx64m -cp "$cp:build/tests" DeviceCycles
: > build/tests/probe-url
java -Xmx64m -cp "$cp:build/tests" DiagnosticsHarness > build/tests/probe-url &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for i in $(seq 600); do
  if [[ -s build/tests/probe-url ]]; then break; fi
  sleep .1
done
node tests/diagnostics.cjs "$(cat build/tests/probe-url)"
