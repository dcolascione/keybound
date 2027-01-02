#!/usr/bin/env bash
# Host test for diagnostic scheduling and caching; no Android hardware is used.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk_root=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk_root:?Set ANDROID_SDK_ROOT to your Android SDK directory}"
platform="$sdk_root/platforms/android-35/android.jar"
test_output=$(mktemp -d)
trap 'rm -rf "$test_output"' EXIT
javac -cp "$platform" -d "$test_output" \
    app/src/main/java/dev/keybound/app/DeviceSupport.java \
    tests/session/android/content/SharedPreferences.java tests/DeviceSupportHarness.java
java -cp "$test_output:$platform" dev.keybound.app.DeviceSupportHarness
javac -d "$test_output" app/src/main/java/dev/keybound/app/FacetSelection.java tests/FacetSelectionHarness.java
java -cp "$test_output" dev.keybound.app.FacetSelectionHarness
