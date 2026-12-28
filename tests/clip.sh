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
dir=$(mktemp -d build/tests/clip.XXXXXXXX)
cleanup() {
  if [[ -n ${pid:-} ]]; then kill "$pid" 2>/dev/null || true; fi
  rm -rf "$dir"
}
trap cleanup EXIT
if [[ ${JINGYU_STRESS:-0} = 1 ]]; then
  javac -d "$dir" -cp "$cp" tests/ClipCycles.java
  java -Xmx64m -cp "$cp:$dir" ClipCycles "$dir"
fi
javac -d "$dir" -cp "$cp" tests/ClipHarness.java
java -Xmx64m -cp "$cp:$dir" ClipHarness "$dir" > "$dir/url" &
pid=$!
for i in $(seq 600); do
  if [[ -s "$dir/url" ]]; then break; fi
  kill -0 "$pid"
  sleep .1
done
node tests/clip.cjs "$(head -1 "$dir/url")"
touch "$dir/finished"
wait "$pid"
pid=
grep '^PASS' "$dir/url"
