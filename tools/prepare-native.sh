#!/usr/bin/env bash
# Import only the matching upstream JNI libraries, never upstream app code or signatures.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build app/src/main/jniLibs
archive=build/android-airplay-server-0.0.36.apk
if [[ ! -f "$archive" ]]; then
  curl -fL --retry 3 https://github.com/jqssun/android-airplay-server/releases/download/v0.0.36/app-release.apk -o "$archive.tmp"
  mv "$archive.tmp" "$archive"
fi
echo "b8c7c595ed93f91562feedce92c27800f08f9c84df424f6ac2045e82324cf2a4  $archive" | shasum -a 256 -c -
for abi in arm64-v8a armeabi-v7a x86_64; do
  mkdir -p "app/src/main/jniLibs/$abi"
  for name in airplay_native c++_shared crypto oboe; do
    unzip -p "$archive" "lib/$abi/lib$name.so" > "app/src/main/jniLibs/$abi/lib$name.so"
  done
done
