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
echo 'package android.os; public class Build { public static String HARDWARE="test", BRAND="test"; public static class VERSION { public static int SDK_INT=24; } }' >"$out/Build.java"
echo 'package android.os; public class SystemClock { public static long elapsedRealtime() { return System.nanoTime()/1000000; } }' >"$out/SystemClock.java"
echo 'package android.content; public class Context {}' >"$out/Context.java"
for type in EGLConfig EGLContext EGLDisplay; do
  echo "package android.opengl; public final class $type {}" >"$out/$type.java"
done
echo 'package android.opengl; public final class EGLSurface { public android.view.Surface target; }' >"$out/EGLSurface.java"
echo 'package android.opengl; public final class Matrix { public static void setIdentityM(float[] m, int i) {} }' >"$out/Matrix.java"
echo 'package android.util; public final class Log {
    public static int i(String tag, String msg) { return 0; }
    public static int w(String tag, String msg) { return 0; }
    public static int w(String tag, String msg, Throwable cause) { System.err.println(msg + ": " + cause); return 0; }
    public static int e(String tag, String msg, Throwable cause) { System.err.println("Simulated driver: " + msg + ": " + cause); return 0; }
}' >"$out/Log.java"
cp="$classes:$stdlib:$platform"
javac -d "$out" -cp "$cp" "$out"/*.java tests/mirror/*.java tests/mirror/display/*.java
java -Xmx64m -cp "$out:$cp" MirrorOutput
java -Xmx64m -cp "$out:$cp" DisplayLoop
if [[ -n ${BASELINE_JAR:-} ]]; then
  test -f "$BASELINE_JAR"
  java -Xmx64m -cp "$out:$BASELINE_JAR:$cp" DisplayLoop baseline
fi
java -Xmx64m -cp "$out:$cp" DisplayLoop current
