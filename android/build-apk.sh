#!/usr/bin/env bash
# Build Teleport-v3.0.3.apk without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# Requires: JDK 17, Android SDK platform 34 + build-tools 34, python3 with Pillow.
set -euo pipefail
cd "$(dirname "$0")"

[ -n "${JAVA_HOME:-}" ] && PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_SDK_ROOT}}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KEYSTORE="${KEYSTORE:-$PWD/debug.keystore}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEY_PASS="${KEY_PASS:-android}"
OUT="${OUT:-$PWD/../Teleport.apk}"
if [ ! -f "$KEYSTORE" ]; then
  echo "No keystore found - generating a local debug keystore (never commit it)"
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi
BUILD="$PWD/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/res" "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"

# --- Launcher mipmaps: emerald compass on deep-navy squircle (v2.4) ---
python3 - <<'PY'
import math
import os
from PIL import Image, ImageDraw

def make_icon(size):
    scale = 8  # supersample for clean edges at small sizes
    s = size * scale
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    black = (46, 230, 107, 255)  # emerald needle/ring
    white = (10, 17, 34, 255)     # deep navy squircle
    # Deep-navy rounded squircle filling the canvas.
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=int(s * 0.235), fill=white)
    cx = cy = s / 2
    # Emerald compass ring.
    ring_r = s * 0.315
    ring_w = max(2, int(s * 0.045))
    d.ellipse([cx - ring_r, cy - ring_r, cx + ring_r, cy + ring_r],
              outline=black, width=ring_w)
    # Compass needle: elongated diamond, tilted to north-east,
    # solid emerald with a navy centre dot.
    angle = math.radians(-45)  # needle axis pointing NE
    length = s * 0.255         # centre to tip
    half_w = s * 0.082         # centre to side point
    ux, uy = math.cos(angle), math.sin(angle)   # along needle
    vx, vy = -uy, ux                            # across needle
    tip = (cx + ux * length, cy + uy * length)
    tail = (cx - ux * length, cy - uy * length)
    side1 = (cx + vx * half_w, cy + vy * half_w)
    side2 = (cx - vx * half_w, cy - vy * half_w)
    d.polygon([tip, side1, tail, side2], fill=black)
    # Navy centre dot with thin emerald rim.
    dot_r = s * 0.043
    d.ellipse([cx - dot_r, cy - dot_r, cx + dot_r, cy + dot_r],
              fill=white, outline=black, width=max(1, int(s * 0.008)))
    return img.resize((size, size), Image.LANCZOS)

sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
for density, size in sizes.items():
    folder = os.path.join("app/src/main/res", f"mipmap-{density}")
    os.makedirs(folder, exist_ok=True)
    icon = make_icon(size)
    icon.save(os.path.join(folder, "ic_launcher.png"))
    icon.save(os.path.join(folder, "ic_launcher_round.png"))
print("mipmaps generated")
PY

# --- Resources + manifest ---
"$BT/aapt2" compile --dir app/src/main/res -o "$BUILD/res.zip"
"$BT/aapt2" link -o "$BUILD/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java "$BUILD/gen" \
  -A app/src/main/assets \
  "$BUILD/res.zip"

# --- Compile + dex ---
find app/src/main/java "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
"$JAVAC" -encoding UTF-8 -source 17 -target 17 -classpath "$ANDROID_JAR" -d "$BUILD/classes" @"$BUILD/sources.txt"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name '*.class')

# --- Package, align, sign ---
cp "$BUILD/unsigned.apk" "$BUILD/with-dex.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/with-dex.apk" classes.dex)
"$BT/zipalign" -f 4 "$BUILD/with-dex.apk" "$BUILD/aligned.apk"
"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass "pass:$KEYSTORE_PASS" \
  --ks-key-alias "$KEY_ALIAS" --key-pass "pass:$KEY_PASS" \
  --out "$OUT" "$BUILD/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT"
"$BT/aapt2" dump badging "$OUT"
ls -lh "$OUT"
sha256sum "$OUT"
