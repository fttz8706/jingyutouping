#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
jar() { find "$cache/$1" -name "$2-*.jar" | sort -V | tail -1; }
classes=${JINGYU_CLASSES:-app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes}
cp="$classes:$(jar org.nanohttpd/nanohttpd nanohttpd):$(jar org.jetbrains.kotlin/kotlin-stdlib kotlin-stdlib):$(jar org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm kotlinx-coroutines-core-jvm)"
mkdir -p build/tests
dir=$(mktemp -d build/tests/tools.XXXXXXXX)
javac -d "$dir" -cp "$cp" tests/ToolsHarness.java
java -Xmx64m -cp "$cp:$dir" ToolsHarness > "$dir/url" &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; rm -rf "$dir"' EXIT
for i in $(seq 600); do
  if [[ -s "$dir/url" ]]; then break; fi
  kill -0 "$pid" || exit 1
  sleep .1
done
read -r gate report < "$dir/url"
node tests/tools.cjs "$gate" "$report"
grep '^PASS' "$dir/url"
