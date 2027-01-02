#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME first}"
tools="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-36.0.0}"
key="${KEY_DIR:-$HOME/.local/share/jingyu-cast}"
input=app/build/outputs/apk/release/app-release-unsigned.apk
grep -Eq '"versionName"[[:space:]]*:[[:space:]]*"2\.5\.0-alpha1"' "$(dirname "$input")/output-metadata.json" || { echo "请先构建镜屿投屏 2.5 预览版" >&2; exit 1; }
out=dist/JingyuCast-2.5.0-alpha1.apk
mkdir -p dist
"$tools/apksigner" sign --ks "$key/release.p12" --ks-pass "file:$key/password" --v4-signing-enabled false --out "$out" "$input"
"$tools/apksigner" verify --verbose "$out"
"$tools/zipalign" -c -P 16 4 "$out"
# AndroidX needs both entries to register private receivers on Android 7.
permissions=$("$tools/aapt" dump permissions "$out")
private_receiver=home.jingyu.cast.preview.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
grep -Fx "permission: $private_receiver" <<< "$permissions"
grep -Fx "uses-permission: name='$private_receiver'" <<< "$permissions"
"$tools/aapt" dump badging "$out" | grep -E "package:|application-label:|SdkVersion:|launchable-activity:|sdkVersion:|native-code:"
(cd dist && shasum -a 256 JingyuCast-2.5.0-alpha1.apk > SHA256SUMS
for stable in JingyuCast-2.2.0-alpha2.apk JingyuCast-2.2.0-alpha1.apk JingyuCast-2.1.0-alpha1.apk JingyuCast-2.0.0-alpha1.apk JingyuCast-1.9.0-alpha1.apk JingyuCast-1.8.0-alpha1.apk JingyuCast-1.7.0-alpha1.apk JingyuCast-1.6.0-alpha1.apk JingyuCast-1.5.0-alpha1.apk JingyuCast-1.4.0-alpha1.apk JingyuCast-1.3.0-alpha1.apk JingyuCast-1.2.0-alpha3.apk JingyuCast-1.2.0-alpha2.apk JingyuCast-1.2.0-alpha1.apk JingyuCast-1.1.0.apk JingyuCast-1.0.0.apk; do
  if [[ -e "$stable" ]]; then shasum -a 256 "$stable" >> SHA256SUMS; fi
done
)
