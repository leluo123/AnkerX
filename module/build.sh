#!/bin/bash
# AnkerX 构建脚本：javac + d8 + aapt2 + zipalign + apksigner（沿用 netschedspy 的构建流水线）
set -e
cd "$(dirname "$0")"
SDK=C:/Android/Sdk
BT=$SDK/build-tools/36.1.0
ANDROID_JAR=$SDK/platforms/android-37.0/android.jar

rm -rf build/classes build/dex
mkdir -p build/classes build/dex
javac --release 11 -encoding UTF-8 -classpath "$ANDROID_JAR" -d build/classes $(find src -name '*.java')
# 关键：删掉 Xposed API 的编译期 stub 类，否则 LSPosed 会拒绝加载
rm -rf build/classes/de
"$BT/d8.bat" --min-api 26 --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class')

"$BT/aapt2.exe" compile --dir res -o build/res.zip
"$BT/aapt2.exe" link -o build/base.apk --manifest AndroidManifest.xml -I "$ANDROID_JAR" build/res.zip -A assets --min-sdk-version 26 --target-sdk-version 36 --version-code 1 --version-name 1.0

python3 - <<'EOF'
import zipfile
zin = zipfile.ZipFile('build/base.apk')
zout = zipfile.ZipFile('build/unsigned.apk', 'w', zipfile.ZIP_DEFLATED)
for it in zin.infolist():
    if it.filename == 'assets/xposed_init':
        zout.writestr(it, 'com.hermes.ankerx.MainHook')
    else:
        zout.writestr(it, zin.read(it.filename))
zout.write('build/dex/classes.dex', 'classes.dex')
zout.close()
EOF

"$BT/zipalign.exe" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f build/ks.jks ]; then
  keytool -genkeypair -keystore build/ks.jks -alias hermes -keyalg RSA -keysize 2048 -validity 3650 -storepass android -keypass android -dname "CN=hermes" 2>/dev/null
fi
"$BT/apksigner.bat" sign --ks build/ks.jks --ks-pass pass:android --key-pass pass:android --v1-signing-enabled true --v2-signing-enabled true --out AnkerX.apk build/aligned.apk
ls -la AnkerX.apk
