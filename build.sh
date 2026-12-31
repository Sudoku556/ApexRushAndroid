#!/bin/sh
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_SDK:-$HOME/android-sdk}"
BT="${BUILD_TOOLS:-$SDK/build-tools/36.0.0}"
AJ="$SDK/platforms/android-34/android.jar"
[ -f "$AJ" ] || { echo "missing $AJ"; exit 1; }
[ -f "$BT/lib/d8.jar" ] || { echo "missing $BT/lib/d8.jar (set BUILD_TOOLS=...)"; exit 1; }
command -v aapt2 >/dev/null || { echo "aapt2 not found (pkg install aapt2)"; exit 1; }
command -v python3 >/dev/null || { echo "python3 not found (pkg install python)"; exit 1; }
rm -rf build
mkdir -p build/classes build/gen build/dex
echo "[1/6] resources"
aapt2 compile --dir res -o build/res.zip
aapt2 link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml --auto-add-overlay -R build/res.zip --java build/gen \
  --min-sdk-version 24 --target-sdk-version 34 --version-code 1 --version-name 1.0 -A assets -0 .wav -0 .mp3 -0 .ogg -0 .m4a
echo "[2/6] javac"
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$AJ" -d build/classes $(find src build/gen -name '*.java')
echo "[3/6] d8"
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 24 --lib "$AJ" --output build/dex $(find build/classes -name '*.class')
echo "[4/6] pack + align"
python3 pack.py build/base.apk build/dex/classes.dex build/aligned.apk
echo "[5/6] keystore"
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias apex -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=ApexRush"
echo "[6/6] sign"
java -jar "$BT/lib/apksigner.jar" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out ApexRush.apk build/aligned.apk
rm -f ApexRush.apk.idsig
ls -lh ApexRush.apk
echo "done: termux-open ApexRush.apk"
