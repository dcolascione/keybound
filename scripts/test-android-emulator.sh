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
    "${a[@]}" shell rm -f /sdcard/keybound-smoke.xml
    "${a[@]}" shell uiautomator dump /sdcard/keybound-smoke.xml >/dev/null || true
    if "${a[@]}" exec-out cat /sdcard/keybound-smoke.xml >"$tmp/window.xml" &&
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
