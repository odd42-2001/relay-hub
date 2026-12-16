#!/bin/sh
# 中转站仪表盘 构建脚本（无 gradle：aapt2 + javac + d8 + apksigner）
# 环境：Debian chroot (aarch64) + qemu-x86_64-static 运行官方 x86_64 build-tools
set -e

# 可用环境变量覆盖：ANDROID_SDK_ROOT、QEMU（aarch64 主机上用来跑 x86_64 build-tools 的前缀，x86_64 主机设为空）、
# OUT_DIR（输出目录，默认 ./dist）、BUILD_DIR（中间件目录，默认 ./build）
SDK=${ANDROID_SDK_ROOT:-/opt/android-sdk}
BT=$SDK/build-tools/35.0.0
ANDROID_JAR=$SDK/platforms/android-34/android.jar
if [ "$(uname -m)" = "x86_64" ]; then
  Q=${QEMU-}
else
  Q=${QEMU-qemu-x86_64-static}
fi
if [ -n "$Q" ]; then export LD_LIBRARY_PATH=$BT/lib64:$BT/lib; fi

ROOT=$(cd "$(dirname "$0")" && pwd)
SRC=$ROOT/app/src/main
OUT=${OUT_DIR:-$ROOT/dist}
KEYS=$ROOT/keys
B=${BUILD_DIR:-$ROOT/build}

APK_NAME=relay-hub-1.1.77.apk
KS=$KEYS/relayhub.jks
KS_PASS=relayhub

mkdir -p "$OUT" "$KEYS"

echo "== 0. keystore =="
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias relayhub -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=RelayHub, O=Eta, C=CN" >/dev/null 2>&1
  echo "   已生成 $KS"
fi

rm -rf "$B"
mkdir -p "$B/compiled" "$B/gen" "$B/classes" "$B/dex"

echo "== 1. aapt2 compile =="
$Q "$BT/aapt2" compile --dir "$SRC/res" -o "$B/compiled/res.zip"

echo "== 2. aapt2 link =="
$Q "$BT/aapt2" link -o "$B/app.unsigned.apk" \
  -I "$ANDROID_JAR" \
  -A "$SRC/assets" \
  --manifest "$SRC/AndroidManifest.xml" \
  -R "$B/compiled/res.zip" \
  --java "$B/gen" \
  --auto-add-overlay

echo "== 3. javac =="
find "$SRC/java" -name '*.java' > "$B/sources.txt"
find "$B/gen" -name 'R.java' >> "$B/sources.txt"
javac -encoding UTF-8 --release 11 -nowarn \
  -classpath "$ANDROID_JAR" \
  -d "$B/classes" @"$B/sources.txt"

echo "== 4. d8 =="
find "$B/classes" -name '*.class' > "$B/classes.txt"
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api 26 --release --lib "$ANDROID_JAR" \
  --output "$B/dex" @"$B/classes.txt"

echo "== 5. 合并 dex =="
python3 - "$B" <<'PY'
import sys, zipfile
b = sys.argv[1]
src = b + '/app.unsigned.apk'
dst = b + '/app.merged.apk'
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        zout.writestr(item, zin.read(item.filename))
    zout.write(b + '/dex/classes.dex', 'classes.dex')
print('   merged ->', dst)
PY

echo "== 6. zipalign =="
$Q "$BT/zipalign" -f -p 4 "$B/app.merged.apk" "$B/app.aligned.apk"

echo "== 7. 签名 =="
java -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-key-alias relayhub \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --min-sdk-version 26 \
  --out "$OUT/$APK_NAME" "$B/app.aligned.apk"

echo "== 8. 校验 =="
java -jar "$BT/lib/apksigner.jar" verify --min-sdk-version 26 "$OUT/$APK_NAME"
python3 - "$SRC/assets" "$OUT/$APK_NAME" <<'PYASSET'
import sys, zipfile, pathlib, hashlib
assets, apk = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
with zipfile.ZipFile(apk) as package:
    for source in assets.rglob('*'):
        if source.is_file():
            entry = 'assets/' + source.relative_to(assets).as_posix()
            assert package.read(entry) == source.read_bytes(), 'Missing/changed packaged asset: '+entry
    shader=package.read('assets/shaders/coui_glass_card.agsl')
    assert len(shader)>10000, 'Missing complete card shader'
    print('   assets verified; card shader SHA256:', hashlib.sha256(shader).hexdigest())
PYASSET
ls -lh "$OUT/$APK_NAME"
echo "构建完成：$OUT/$APK_NAME"
