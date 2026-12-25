#!/usr/bin/env bash
set -e
cd "$(dirname "$0")/.."
mkdir -p build/native-source
cd build/native-source
fetch_source(){
  if [ ! -f "$3.tar.gz" ]; then curl -fSsL --retry 2 "https://codeload.github.com/$1/tar.gz/$2" -o "$3.tmp" && mv "$3.tmp" "$3.tar.gz"; fi
}
fetch_source jqssun/android-airplay-server a46cca0a6a1274e9e33c0e750f0f1c1eb1d881ea android-airplay-server
fetch_source FDH2/UxPlay df67c212a433cf6dda3676dd40c097900d24e645 UxPlay
fetch_source libimobiledevice/libplist f41b1ea67045e0c09339974d83e389972d84f166 libplist
fetch_source viaduck/openssl-cmake 4edd36a8dab5f85a8f92650b5bdf6e0cab13aab8 openssl-cmake
fetch_source FFmpeg/FFmpeg 38b88335f99e76ed89ff3c93f877fdefce736c13 ffmpeg
fetch_source openssl/openssl openssl-3.4.4 openssl
fetch_source google/oboe 1.9.3 oboe
shasum -a 256 -c ../../tools/native-source.sha256
