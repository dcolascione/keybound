#!/usr/bin/env bash
# Dependency-free alternative to Gradle: JDK 17+ and Android SDK 35 build tools.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk_root=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk_root:?Set ANDROID_SDK_ROOT to your Android SDK directory}"
build_tools="$sdk_root/build-tools/35.0.0"
platform="$sdk_root/platforms/android-35/android.jar"
jdk_bin=${JAVA_HOME:+$JAVA_HOME/bin/}
version_code=$(sed -nE "s/.*versionCode ([0-9]+);.*/\1/p" app/build.gradle)
version_name=$(sed -nE "s/.*versionName '([^']+)'.*/\1/p" app/build.gradle)
[[ "$version_code" =~ ^[0-9]+$ && "$version_name" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
output="$PWD/manual-build"
rm -rf "$output"
mkdir -p "$output/classes" "$output/compiled" "$output/dex" "$output/generated"
"$build_tools/aapt2" compile --dir app/src/main/res -o "$output/compiled/resources.zip"
# AGP sets the manifest package from the namespace; aapt2 requires it explicitly.
sed 's/<manifest /<manifest package="dev.keybound.app" /' app/src/main/AndroidManifest.xml > "$output/AndroidManifest.xml"
"$build_tools/aapt2" link -o "$output/base.apk" --manifest "$output/AndroidManifest.xml" -I "$platform" --min-sdk-version 31 --target-sdk-version 35 --version-code "$version_code" --version-name "$version_name" --java "$output/generated" -A app/src/main/assets "$output/compiled/resources.zip"
"${jdk_bin}javac" -source 17 -target 17 -classpath "$platform" -d "$output/classes" app/src/main/java/dev/keybound/app/*.java "$output/generated/dev/keybound/app/R.java"
"${jdk_bin}jar" --create --file "$output/classes.jar" -C "$output/classes" .
JAVA_HOME=${JAVA_HOME:-} "$build_tools/d8" --release --min-api 31 --lib "$platform" --output "$output/dex" "$output/classes.jar"
cp "$output/base.apk" "$output/with-dex.apk"
(cd "$output/dex" && zip -q "$output/with-dex.apk" classes*.dex)
"$build_tools/zipalign" -p -f 4 "$output/with-dex.apk" "$output/keybound-unsigned.apk"
if [[ -n ${KEYBOUND_KEYSTORE:-} ]]; then
    : "${KEYBOUND_PASSWORD_FILE:?Set KEYBOUND_PASSWORD_FILE to the keystore password file}"
    "$build_tools/apksigner" sign --ks "$KEYBOUND_KEYSTORE" --ks-key-alias keybound --ks-pass "file:$KEYBOUND_PASSWORD_FILE" --out "$output/Keybound.apk" "$output/keybound-unsigned.apk"
    "$build_tools/apksigner" verify --verbose "$output/Keybound.apk"
    echo "$output/Keybound.apk"
else
    echo "Unsigned APK: $output/keybound-unsigned.apk"
    echo 'To sign, set KEYBOUND_KEYSTORE and KEYBOUND_PASSWORD_FILE and run again.'
fi
