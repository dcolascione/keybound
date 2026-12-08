#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
test_output=$(mktemp -d)
trap 'rm -rf "$test_output"' EXIT
javac -d "$test_output" app/src/main/java/dev/keybound/app/{Pki,CsrSubject,CsrSettings,IdentityFiles,IdentityChoice,IdentityRow,KeyUse,IdentityCatalog,KeyboundApp}.java tests/session/android/{app,content,net,os,security}/*.java tests/session/dev/keybound/app/*.java
java -cp "$test_output" dev.keybound.app.SessionHarness
java -cp "$test_output" dev.keybound.app.PolicyHarness
