#!/usr/bin/env bash
# Run after :app:assembleRelease. These JVM doubles live outside the Android source set.
set -euo pipefail
cd "$(dirname "$0")/.."
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
stdlib=$(find "$cache/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-*.jar' | sort -V | tail -1)
case ${VARIANT:-release} in
  debug) classes=app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes ;;
  release) classes=app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes ;;
  *) exit 2 ;;
esac
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME to the Android SDK directory}}
platform=$(find "$sdk/platforms" -name android.jar | sort -V | tail -1)
test -f "$platform"
mkdir -p build/tests
out=$(mktemp -d build/tests/mirror.XXXXXXXX)
trap 'rm -rf "$out"' EXIT
echo 'package android.os; public class Build { public static String HARDWARE="test", BRAND="test"; }' >"$out/Build.java"
echo 'package android.os; public class SystemClock { public static long elapsedRealtime() { return System.nanoTime()/1000000; } }' >"$out/SystemClock.java"
echo 'package android.content; public class Context {}' >"$out/Context.java"
cp="$classes:$stdlib:$platform"
javac -d "$out" -cp "$cp" "$out"/*.java tests/mirror/*.java
java -Xmx64m -cp "$out:$cp" MirrorOutput
