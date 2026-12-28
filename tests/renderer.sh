#!/usr/bin/env bash
# Optional protocol test. Requires async-upnp-client in the caller's Python environment.
set -euo pipefail
cd "$(dirname "$0")/.."
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
jar() { find "$cache/$1" -name "$2-*.jar" | sort -V | tail -1; }
classes=${JINGYU_CLASSES:-app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes}
cp="$classes:$(jar org.nanohttpd/nanohttpd nanohttpd):$(jar org.jetbrains.kotlin/kotlin-stdlib kotlin-stdlib):$(jar org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm kotlinx-coroutines-core-jvm)"
mkdir -p build/tests
dir=$(mktemp -d build/tests/renderer.XXXXXXXX)
trap 'rm -rf "$dir"' EXIT
javac -d "$dir" -cp "$cp" tests/RendererHarness.java
python3 tests/renderer.py "$cp:$dir"
