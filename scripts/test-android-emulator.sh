#!/usr/bin/env bash
# Run against an already booted disposable Android emulator, not a real phone.
set -euo pipefail
apk="${1:?Pass a test-signed APK}"
adb="${ADB:-adb}"
serial="${ANDROID_SERIAL:?Set ANDROID_SERIAL to the emulator serial}"
[[ "$serial" == emulator-* ]]
a=("$adb" -s "$serial")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
"${a[@]}" shell wm dismiss-keyguard
"${a[@]}" install -r "$apk"
"${a[@]}" shell am force-stop dev.keybound.app
"${a[@]}" shell am start -W -n dev.keybound.app/.MainActivity
ui(){
  for attempt in 1 2 3; do
    "${a[@]}" shell rm -f /data/local/tmp/keybound-smoke.xml
    "${a[@]}" shell uiautomator dump /data/local/tmp/keybound-smoke.xml >/dev/null || true
    if "${a[@]}" exec-out cat /data/local/tmp/keybound-smoke.xml >"$tmp/window.xml" &&
      grep -q '<hierarchy' "$tmp/window.xml"; then return; fi
    sleep 1
  done
  return 1
}
tap(){
  ui
  local x y
  read -r x y < <(python3 - "$tmp/window.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as E
needle = sys.argv[2].casefold()
for e in E.parse(sys.argv[1]).iter("node"):
    if needle in {(e.get(k) or "").casefold() for k in ("text", "content-desc")}:
        x, y, right, bottom = map(int, re.findall(r"\d+", e.get("bounds")))
        print((x + right) // 2, (y + bottom) // 2)
        break
else:
    sys.exit("Missing UI node: " + sys.argv[2])
PY
  )
  "${a[@]}" shell input tap "$x" "$y"
}
wait_for_results(){
  local previous="${1:-}"
  for i in $(seq 1 25); do
    if ui && grep -q 'text="Tested ' "$tmp/window.xml" && grep -q ' profiles"' "$tmp/window.xml" &&
      { [[ -z "$previous" ]] || ! grep -q 'Refreshing' "$tmp/window.xml"; }; then
      return
    fi
    sleep 2
  done
  cat "$tmp/window.xml"
  "${a[@]}" logcat -d -s AndroidRuntime
  return 1
}
tap Menu
tap 'Device Support'
wait_for_results
grep -q 'content-desc="Sort by Profile' "$tmp/window.xml"
grep -q 'content-desc="Sort by Software' "$tmp/window.xml"
tap Filters
ui
grep -q 'Filter device support' "$tmp/window.xml"
tap Cancel
tap Refresh
wait_for_results refreshed
echo 'Passed Android UI: Device Support scan, table, filter dialog and refresh.'
"${a[@]}" shell input keyevent KEYCODE_BACK
tap Menu
tap 'About Keybound'
ui
grep -q 'BSD 3-Clause' "$tmp/window.xml"
tap Close
tap Menu
tap Settings
ui
grep -q 'Remind me 24 hours after I mark a CSR as sent' "$tmp/window.xml"
tap Done
echo 'Passed Android UI: About dialog and CSR reminder setting.'
tap '+ Add identity'
ui
grep -q 'Certificate workbench' "$tmp/window.xml"
if grep -q 'text="Organization (O)"' "$tmp/window.xml"; then
  echo 'Field picker visible before opening it' >&2; exit 1
fi
tap 'Add certificate field'
tap 'Organization (O)'
ui
grep -q 'Remove Organization (O)' "$tmp/window.xml"
tap 'About Organization (O)'
ui
grep -q 'Organization (O)' "$tmp/window.xml"
tap OK
tap 'Add certificate field'
ui
grep -q 'DNS name' "$tmp/window.xml"
if grep -Eq 'text="(Extensions|Serial number)"' "$tmp/window.xml"; then
  echo 'Section wrapper or issuer-only field exposed in CSR picker' >&2; exit 1
fi
tap 'DNS name'
ui
grep -q 'Remove DNS name' "$tmp/window.xml"
tap 'Add alternative name'
tap 'Email'
ui
grep -q 'Remove Email' "$tmp/window.xml"
tap 'Remove DNS name'
ui
grep -q 'Remove Email' "$tmp/window.xml"
tap 'Remove Email'
tap 'Remove Main name (CN)'
tap 'Add certificate field'
tap 'Main name (CN)'
"${a[@]}" shell input text preview
tap Next
ui
grep -q '2 of 3 · Hardware key' "$tmp/window.xml"
tap Next
ui
grep -q '3 of 3 · Review' "$tmp/window.xml"
if grep -q 'View certificate structure' "$tmp/window.xml"; then
  echo 'Unexpected duplicate tree in Review' >&2; exit 1
fi
tap 'Self-sign on this device'
ui
grep -q 'Expires after (days)' "$tmp/window.xml"
tap Back
tap Cancel
echo 'Passed Android UI: fields-first selector, review, and self-signed expiry.'
