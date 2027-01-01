#!/usr/bin/env bash
set -euo pipefail

PROJ="$(cd "$(dirname "$0")" && pwd)"
ANDROID_JAR="${ANDROID_JAR:-$PROJ/sdk/android.jar}"
KEYSTORE="${KEYSTORE:-$PROJ/streamx-dev.jks}"
KS_ALIAS="${KS_ALIAS:-streamx}"
ORIG_APK="${ORIG_APK:-$PROJ/orig/streamx.apk}"
OUT_APK="${OUT_APK:-$PROJ/StreamX-v2.1.2-hardened.apk}"
BUILD_DIR="$PROJ/build"
APKTOOL_OUT="$PROJ/apktool_out"

if [ ! -f "$ANDROID_JAR" ]; then
  echo "Missing android.jar at: $ANDROID_JAR (or set ANDROID_JAR=/path/to/android.jar)"
  exit 1
fi

if [ ! -f "$KEYSTORE" ]; then
  echo "Missing signing keystore at: $KEYSTORE (or set KEYSTORE=/path/to/your.jks)"
  exit 1
fi

if [ ! -d "$APKTOOL_OUT/smali/org/videolan" ] || [ ! -d "$APKTOOL_OUT/lib" ]; then
  if [ ! -f "$ORIG_APK" ]; then
    echo "Missing base StreamX v1.6 APK at: $ORIG_APK"
    echo "Place original streamx.apk at $ORIG_APK so LibVLC native libs & runtime deps can be packaged."
    exit 1
  fi
  echo "Decoding base APK into apktool_out/..."
  apktool d -f -o "$APKTOOL_OUT" "$ORIG_APK"
fi

if [ -z "${KS_PASS:-}" ]; then
  if [ -f "$PROJ/.ks_pass" ]; then
    KS_PASS="$(cat "$PROJ/.ks_pass")"
  else
    read -rsp "Keystore password: " KS_PASS
    echo
  fi
fi
KEY_PASS="${KEY_PASS:-$KS_PASS}"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/stage" "$BUILD_DIR/stub_classes" "$BUILD_DIR/app_classes" "$BUILD_DIR/dex"

echo "1/6 Staging LibVLC deps, resources, manifest, and assets..."
cp "$APKTOOL_OUT/apktool.yml" "$BUILD_DIR/stage/apktool.yml"
python3 - "$BUILD_DIR/stage/apktool.yml" <<'PYEOF'
import sys, re
p = sys.argv[1]
txt = open(p, "r", encoding="utf-8").read()
txt = re.sub(r'versionCode:\s*\d+', 'versionCode: 18', txt)
txt = re.sub(r'versionName:\s*\S+', 'versionName: 2.1.2', txt)
open(p, "w", encoding="utf-8").write(txt)
PYEOF

cp "$PROJ/app/src/main/AndroidManifest.xml" "$BUILD_DIR/stage/AndroidManifest.xml"
cp -r "$PROJ/app/src/main/res" "$BUILD_DIR/stage/res"
cp -r "$APKTOOL_OUT/lib" "$BUILD_DIR/stage/lib"
cp -r "$APKTOOL_OUT/assets" "$BUILD_DIR/stage/assets"
rm -rf "$BUILD_DIR/stage/assets/ott" "$BUILD_DIR/stage/assets/music"
cp -r "$PROJ/app/src/main/assets/"* "$BUILD_DIR/stage/assets/"
cp -r "$APKTOOL_OUT/smali" "$BUILD_DIR/stage/smali"
rm -rf "$BUILD_DIR/stage/smali/com/antigem/streamx"

echo "2/6 Packing base APK (deps classes.dex + resources + LibVLC) with apktool..."
apktool b "$BUILD_DIR/stage" -o "$BUILD_DIR/base_unsigned.apk"

echo "3/6 Compiling LibVLC compile-only stubs..."
find "$PROJ/stubs" -name "*.java" > "$BUILD_DIR/stubs.txt"
javac -source 11 -target 11 -cp "$ANDROID_JAR" -d "$BUILD_DIR/stub_classes" @"$BUILD_DIR/stubs.txt"

echo "4/6 Compiling hardened StreamX Java sources..."
find "$PROJ/app/src/main/java" -name "*.java" > "$BUILD_DIR/sources.txt"
javac -source 11 -target 11 -Xlint:deprecation -cp "$ANDROID_JAR:$BUILD_DIR/stub_classes" -d "$BUILD_DIR/app_classes" @"$BUILD_DIR/sources.txt"

echo "5/6 Converting StreamX classes to DEX (classes2.dex) with d8..."
d8 --min-api 24 --lib "$ANDROID_JAR" --classpath "$BUILD_DIR/stub_classes" \
  --output "$BUILD_DIR/dex" $(find "$BUILD_DIR/app_classes" -name "*.class")

echo "6/6 Injecting classes2.dex, aligning, and signing APK..."
python3 - "$BUILD_DIR/base_unsigned.apk" "$BUILD_DIR/dex/classes.dex" "$BUILD_DIR/aligned.apk" <<'PYEOF'
import sys, zipfile
src, dex2_path, dst = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(src, "r") as zin, zipfile.ZipFile(dst, "w") as zout:
    for info in zin.infolist():
        if info.filename == "classes2.dex":
            continue
        data = zin.read(info.filename)
        ni = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        ni.compress_type = info.compress_type
        ni.external_attr = info.external_attr
        if info.compress_type == zipfile.ZIP_STORED:
            align = 16384 if info.filename.endswith(".so") else 4
            cur = zout.fp.tell()
            hdr = 30 + len(ni.filename.encode("utf-8"))
            pad = (align - ((cur + hdr) % align)) % align
            if pad:
                ni.extra = b"\x00" * pad
        zout.writestr(ni, data)
    with open(dex2_path, "rb") as df:
        zout.writestr("classes2.dex", df.read(), compress_type=zipfile.ZIP_DEFLATED)
PYEOF

KS_PASS="$KS_PASS" KEY_PASS="$KEY_PASS" apksigner sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KS_ALIAS" \
  --ks-pass env:KS_PASS \
  --key-pass env:KEY_PASS \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

apksigner verify --verbose "$OUT_APK" | head -n 12
echo "Built & verified: $OUT_APK"
