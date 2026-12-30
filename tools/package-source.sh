#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./tools/fetch-source.sh
mkdir -p dist
archive="dist/JingyuCast-source-2.2.0-alpha2.zip"
temp="build/JingyuCast-source-$$.zip"
zip -qr -1 "$temp" LICENSE README.md NOTICE.md AGENT.md todo.md .gitignore app/src app/build.gradle.kts app/proguard-rules.pro build.gradle.kts settings.gradle.kts gradle.properties gradle gradlew gradlew.bat tools tests docs build/native-source -x '*/jniLibs/*' '*.pyc' '*.DS_Store'
unzip -tq "$temp"
mv "$temp" "$archive"
