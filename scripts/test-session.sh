#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
test_output=$(mktemp -d)
trap 'rm -rf "$test_output"' EXIT
sdk_root=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk_root:?Set ANDROID_SDK_ROOT to your Android SDK directory}"
javac -cp "$sdk_root/platforms/android-35/android.jar" -d "$test_output" app/src/main/java/dev/keybound/app/{Pki,CsrSubject,CsrSettings,IdentityFiles,IdentityChoice,EnrollmentKey,IdentityRow,KeyUse,IdentityCatalog,KeyboundApp}.java tests/session/android/{app,content,net,os,security}/*.java tests/session/dev/keybound/app/*.java
java -cp "$test_output:$sdk_root/platforms/android-35/android.jar" dev.keybound.app.SessionHarness
java -cp "$test_output:$sdk_root/platforms/android-35/android.jar" dev.keybound.app.PolicyHarness
