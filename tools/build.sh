#!/bin/bash
# Builds the Sabicord module (android/) and embeds it into a Phoenix APK with LSPatch. Does not install.
# usage: tools/build.sh <emulator|device> [phoenix.apk]
#   emulator: adds --extract-libs (the APK is arm64-only; the x86_64 emulator needs the libs extracted)
#   device:   leaves the libs in the APK, like the stock build
set -euo pipefail

target="${1:?usage: build.sh <emulator|device> [phoenix.apk]}"
here="$(cd "$(dirname "$0")" && pwd)"
module="$here/../android"
out="$here/../build/android"
key="$here/../.local/signing/sabicord-dev.p12"
apk="${2:-$HOME/Downloads/discord-356207-phoenix-unlock-side.apk}"

sdk="$HOME/AppData/Local/Android/Sdk"
build_tools="$sdk/build-tools/36.1.0"
android_jar="$(cygpath -w "$sdk/platforms/android-36/android.jar")"
xposed_jar="$(cygpath -w "$(ls "$HOME"/.gradle/caches/modules-2/files-2.1/de.robv.android.xposed/api/82/*/api-82.jar | head -1)")"
jdk="/c/Program Files/Java/jdk-25/bin"
lspatch_jar="$here/../../Valence/ValenceBundle/android/patches/build/reseam/stage/discord-patches.jar"
export JAVA_HOME="C:/Program Files/Java/jdk-25"

case "$target" in
	emulator) extract=(--extract-libs) ;;
	device) extract=() ;;
	*) echo "unknown target: $target" >&2; exit 2 ;;
esac
[ -f "$key" ] || { echo "missing signing key: $key" >&2; exit 1; }
password="$(cat "$(dirname "$key")/password")"  # machine-only, next to the key
[ -f "$apk" ] || { echo "missing Phoenix APK: $apk" >&2; exit 1; }

rm -rf "$out" && mkdir -p "$out/classes" "$out/dex" "$out/$target"

# Compile errors must stop the build.
mapfile -t sources < <(find "$module/src" -name '*.java')
"$jdk/javac" -encoding UTF-8 --release 11 -Xlint:-options -cp "$android_jar;$xposed_jar" -d "$out/classes" "${sources[@]}"

mapfile -t classes < <(find "$out/classes" -name '*.class' -exec cygpath -w {} \;)
cmd //c "$(cygpath -w "$build_tools/d8.bat")" --min-api 28 --lib "$android_jar" --classpath "$xposed_jar" \
	--output "$(cygpath -w "$out/dex")" "${classes[@]}"

"$build_tools/aapt2.exe" compile --dir "$module/res" -o "$out/res.zip"
"$build_tools/aapt2.exe" link -I "$android_jar" --manifest "$module/AndroidManifest.xml" -A "$module/assets" \
	-o "$out/unsigned.apk" "$out/res.zip"
python -I -c "import sys, zipfile; z = zipfile.ZipFile(sys.argv[1], 'a'); z.write(sys.argv[2], 'classes.dex'); z.close()" \
	"$out/unsigned.apk" "$out/dex/classes.dex"
cmd //c "$(cygpath -w "$build_tools/apksigner.bat")" sign --ks "$(cygpath -w "$key")" --ks-pass "pass:$password" \
	--out "$(cygpath -w "$out/module.apk")" "$(cygpath -w "$out/unsigned.apk")"

"$jdk/java" -cp "$(cygpath -w "$lspatch_jar")" org.lsposed.patch.LSPatch -m "$(cygpath -w "$out/module.apk")" \
	"${extract[@]}" -f -o "$(cygpath -w "$out/$target")" -k "$(cygpath -w "$key")" "$password" poc "$password" "$(cygpath -w "$apk")"

patched="$(ls "$out/$target"/*.apk)"
echo "built: $patched"
case "$target" in
	emulator) echo "install: adb -s emulator-5554 install -r --abi arm64-v8a \"$patched\"" ;;
	device) echo "install: adb -s <S10 serial> install -r \"$patched\"   (same key: the sign-in stays)" ;;
esac
