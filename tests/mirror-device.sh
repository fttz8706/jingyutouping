#!/usr/bin/env bash
# Build a stand-alone, unprivileged instrumentation APK with the actual release dex.
set -euo pipefail
cd "$(dirname "$0")/.."
src=tests/mirror/device
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME}}
tools="$sdk/build-tools/${BUILD_TOOLS:-36.0.0}"
platform=$(find "$sdk/platforms" -name android.jar | sort -V | tail -1)
classes=app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes
release=${1:-app/build/outputs/apk/release/app-release-unsigned.apk}
if [[ ! -f "$release" || ! -d "$classes" ]]; then
    echo 'Run :app:assembleRelease first, using the same source as the APK.' >&2
    exit 1
fi
mkdir -p build/tests
out=$(mktemp -d build/tests/mirror-device.XXXXXXXX)
trap 'rm -rf "$out"' EXIT
compiled="$out/classes"
mkdir "$compiled" "$out/dex"
javac -J-Xmx150m -proc:none -cp "$platform:$classes" -d "$compiled" "$src/MirrorProbe.java"
"$tools/d8" --min-api 24 --lib "$platform" --classpath "$classes" --output "$out/dex" "$compiled"/home/jingyu/cast/mirrortest/*.class
"$tools/aapt2" link -I "$platform" --manifest "$src/AndroidManifest.xml" -o "$out/manifest.apk"
python3 - "$release" "$out" <<'PY'
from pathlib import Path
import re, sys
from zipfile import ZipFile, ZIP_DEFLATED
folder = Path(sys.argv[2])
with ZipFile(sys.argv[1]) as app, ZipFile(folder/'manifest.apk', 'a') as probe:
    paths = [p for p in app.namelist() if re.fullmatch(r'classes[0-9]*\.dex', p)]
    expected = {'classes.dex'} | {f'classes{i}.dex' for i in range(2, len(paths) + 1)}
    if set(paths) != expected:
        raise SystemExit("Unexpected release DEX layout")
    for p in paths:
        probe.writestr(p, app.read(p), compress_type=ZIP_DEFLATED, compresslevel=1)
    probe.write(folder/'dex/classes.dex', f'classes{len(paths) + 1}.dex', compress_type=ZIP_DEFLATED)
print(len(paths),'application dex files and one instrumentation dex')
PY
"$tools/zipalign" 4 "$out/manifest.apk" "$out/aligned.apk"
# Disposable test certificate only. The application and its signing key are not modified.
MIRROR_TEST_PASS=$(python3 -c "import secrets; print(secrets.token_hex(20))")
export MIRROR_TEST_PASS
keytool -genkeypair -alias test -keyalg RSA -keysize 2048 -validity 30 -storepass:env MIRROR_TEST_PASS \
    -dname "CN=Mirror Instrumentation Test" -keystore "$out/test.p12" -noprompt
result=build/tests/mirror-device.apk
"$tools/apksigner" sign --ks "$out/test.p12" --ks-pass env:MIRROR_TEST_PASS --v4-signing-enabled false \
    --out "$result" "$out/aligned.apk"
"$tools/apksigner" verify "$result"
echo "Isolated test APK for a disposable Android emulator: $result"
