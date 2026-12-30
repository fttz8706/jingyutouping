#!/usr/bin/env bash
# Replay the reference timeline through the compiled production clock, without launching Android.
set -euo pipefail
cd "$(dirname "$0")/.."
classes=app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
stdlib=$(find "$cache/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-*.jar' | sort -V | tail -1)
if [[ ! -f "$classes/io/github/jqssun/airplay/renderer/MirrorClock.class" || ! -f "$stdlib" ]]; then
    echo 'Run :app:assembleRelease first and use the same Gradle cache.' >&2
    exit 1
fi
mkdir -p build/tests
out=$(mktemp -d build/tests/pacing.XXXXXXXX)
trap 'rm -rf "$out"' EXIT
python3 - > "$out/pts" <<'PY'
import av
with av.open("docs/JingyuCast-Sync.mp4") as source:
    source.streams.video[0].thread_count = 1
    for frame in source.decode(video=0):
        print(int(frame.pts * frame.time_base * 1_000_000))
PY
java -Xmx96m -cp "$classes:$stdlib" tests/mirror/MirrorPacing.java "$out/pts"
