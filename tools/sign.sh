#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME first}"
tools="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-36.0.0}"
key="${KEY_DIR:-$HOME/.local/share/jingyu-cast}"
input=app/build/outputs/apk/release/app-release-unsigned.apk
out=dist/JingyuCast-1.9.0-alpha1.apk
mkdir -p dist
"$tools/apksigner" sign --ks "$key/release.p12" --ks-pass "file:$key/password" --v4-signing-enabled false --out "$out" "$input"
"$tools/apksigner" verify --verbose "$out"
"$tools/zipalign" -c -P 16 4 "$out"
"$tools/aapt" dump badging "$out" | grep -E "package:|application-label:|SdkVersion:|launchable-activity:|sdkVersion:|native-code:"
(cd dist && shasum -a 256 JingyuCast-1.9.0-alpha1.apk > SHA256SUMS
for stable in JingyuCast-1.8.0-alpha1.apk JingyuCast-1.7.0-alpha1.apk JingyuCast-1.6.0-alpha1.apk JingyuCast-1.5.0-alpha1.apk JingyuCast-1.4.0-alpha1.apk JingyuCast-1.3.0-alpha1.apk JingyuCast-1.2.0-alpha3.apk JingyuCast-1.2.0-alpha2.apk JingyuCast-1.2.0-alpha1.apk JingyuCast-1.1.0.apk JingyuCast-1.0.0.apk; do
  if [[ -e "$stable" ]]; then shasum -a 256 "$stable" >> SHA256SUMS; fi
done
)
