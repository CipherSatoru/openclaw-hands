#!/bin/bash
set -e

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
ANDROID_HOME="/usr/lib/android-sdk"
BUILD_TOOLS="$ANDROID_HOME/build-tools/34.0.0"
PLATFORM="$ANDROID_HOME/platforms/android-29/android.jar"
PACKAGE="com.openclaw.hands"

# Check for platform
if [ ! -f "$PLATFORM" ]; then
    PLATFORM=$(ls "$ANDROID_HOME/platforms/"*/android.jar 2>/dev/null | head -1)
fi

GEN_DIR="$PROJECT_DIR/gen"
OBJ_DIR="$PROJECT_DIR/build/obj"
OUT_DIR="$PROJECT_DIR/build/out"
APK_UNSIGNED="$OUT_DIR/openclaw-hands-unaligned.apk"
APK_ALIGNED="$OUT_DIR/openclaw-hands-aligned.apk"
APK_FINAL="$PROJECT_DIR/openclaw-hands.apk"

echo "=== OpenClaw Hands Build ==="
echo "ANDROID_HOME: $ANDROID_HOME"
echo "BUILD_TOOLS: $BUILD_TOOLS"
echo "PLATFORM: $PLATFORM"

rm -rf "$GEN_DIR" "$OBJ_DIR" "$OUT_DIR"
mkdir -p "$GEN_DIR" "$OBJ_DIR" "$OUT_DIR" "$GEN_DIR/com/openclaw/hands"

# Step 1: Compile resources
echo "[1/7] Compiling resources..."
RES_DIR="$PROJECT_DIR/src/main/res"
MANIFEST="$PROJECT_DIR/AndroidManifest.xml"

"$BUILD_TOOLS/aapt2" compile \
    -o "$OBJ_DIR/compiled_resources.zip" \
    "$RES_DIR/values/strings.xml" \
    "$RES_DIR/values/styles.xml" \
    "$RES_DIR/layout/activity_main.xml" \
    "$RES_DIR/drawable/ic_launcher.xml" \
    "$RES_DIR/xml/accessibility_config.xml"

# Step 2: Link resources and generate R.java
echo "[2/7] Linking resources and generating R.java..."
"$BUILD_TOOLS/aapt2" link \
    --auto-add-overlay \
    -I "$PLATFORM" \
    --manifest "$MANIFEST" \
    --java "$GEN_DIR" \
    -o "$OBJ_DIR/resources.apk" \
    "$OBJ_DIR/compiled_resources.zip"

# Step 3: Compile Java sources
echo "[3/7] Compiling Java sources..."
SRC_FILES=$(find "$PROJECT_DIR/src/main/java" -name "*.java" | tr '\n' ' ')
GEN_FILES=$(find "$GEN_DIR" -name "*.java" 2>/dev/null | tr '\n' ' ')

javac \
    --release 8 \
    -classpath "$PLATFORM" \
    -d "$OBJ_DIR/classes" \
    -sourcepath "$PROJECT_DIR/src/main/java:$GEN_DIR" \
    $SRC_FILES $GEN_FILES

# Step 4: Create dex
echo "[4/7] Creating dex files..."
"$BUILD_TOOLS/d8" \
    --release \
    --output "$OBJ_DIR" \
    --lib "$PLATFORM" \
    $(find "$OBJ_DIR/classes" -name "*.class" | tr '\n' ' ')

# Step 5: Build APK
echo "[5/7] Building APK..."
cp "$OBJ_DIR/resources.apk" "$APK_UNSIGNED"
cd "$OBJ_DIR"
zip -j "$APK_UNSIGNED" classes.dex

# Step 6: Zipalign
echo "[6/7] Aligning APK..."
"$BUILD_TOOLS/zipalign" -f 4 "$APK_UNSIGNED" "$APK_ALIGNED"

# Step 7: Sign
echo "[7/7] Signing APK..."
DEBUG_KEY="$PROJECT_DIR/debug.keystore"
if [ ! -f "$DEBUG_KEY" ]; then
    keytool -genkeypair \
        -dname "CN=OpenClaw, OU=Dev, O=OpenClaw, L=City, ST=State, C=US" \
        -keystore "$DEBUG_KEY" \
        -storepass android \
        -keypass android \
        -alias debugkey \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000
fi

"$BUILD_TOOLS/apksigner" sign \
    --ks "$DEBUG_KEY" \
    --ks-key-alias debugkey \
    --ks-pass pass:android \
    --key-pass pass:android \
    --out "$APK_FINAL" \
    "$APK_ALIGNED"

echo ""
echo "=== BUILD SUCCESSFUL ==="
echo "APK: $APK_FINAL"
ls -lh "$APK_FINAL"
