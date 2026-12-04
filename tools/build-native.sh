#!/bin/bash
# Builds libsabicord_js.so (QuickJS-ng + android/native/sabicord_js.c) for arm64-v8a with the NDK.
# Phoenix ships arm64 only; the x86_64 emulator runs it through arm64 translation, so one ABI covers both.
# QuickJS-ng (MIT) is downloaded at a pinned version and checked against its SHA-256; nothing is vendored.
# usage: tools/build-native.sh
set -euo pipefail

version=0.18.0
sha256=28bcd89aa3683fd2a946537e5ce3f11cc46b5cbf3383c7561aaef3df5ff9f1dd
here="$(cd "$(dirname "$0")" && pwd)"
out="$here/../build/native"
src="$out/quickjs-$version"
sdk="${ANDROID_HOME:-$HOME/AppData/Local/Android/Sdk}"
ndk="${ANDROID_NDK_HOME:-$(ls -d "$sdk"/ndk/* | sort -V | tail -1)}"
clang="$ndk/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang.cmd"

mkdir -p "$out/arm64-v8a"
if [ ! -d "$src" ]; then
	archive="$out/quickjs-ng-$version.tar.gz"
	curl -sSfL -o "$archive" "https://github.com/quickjs-ng/quickjs/archive/refs/tags/v$version.tar.gz"
	echo "$sha256  $archive" | sha256sum -c - >/dev/null || { echo "checksum mismatch for $archive" >&2; rm -f "$archive"; exit 1; }
	tar xzf "$archive" -C "$out"
fi

w() { cygpath -w "$1"; }
cmd //c "$(w "$clang")" -shared -fPIC -O2 -std=gnu11 -D_GNU_SOURCE -fvisibility=hidden \
	-Wno-implicit-fallthrough -Wno-sign-compare -Wno-unused-parameter \
	-I"$(w "$src")" \
	"$(w "$here/../android/native/sabicord_js.c")" \
	"$(w "$src/quickjs.c")" "$(w "$src/libregexp.c")" "$(w "$src/libunicode.c")" "$(w "$src/dtoa.c")" \
	-lm -Wl,--gc-sections -Wl,-z,max-page-size=16384 -s \
	-o "$(w "$out/arm64-v8a/libsabicord_js.so")"
cp "$src/LICENSE" "$out/LICENSE.quickjs-ng"
echo "built: $out/arm64-v8a/libsabicord_js.so ($(stat -c %s "$out/arm64-v8a/libsabicord_js.so") bytes)"
