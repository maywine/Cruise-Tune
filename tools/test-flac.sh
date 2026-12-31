#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
cmake -S android-app/decoder-flac/src/main/jni -B android-app/decoder-flac/build/host -DCMAKE_BUILD_TYPE=Release -DWITH_ASM=OFF
cmake --build android-app/decoder-flac/build/host --target flacJNI -j 2
cd android-app
./gradlew --no-daemon :app:testDebugUnitTest -PnativeFlacLibraryDir=../decoder-flac/build/host "$@"
