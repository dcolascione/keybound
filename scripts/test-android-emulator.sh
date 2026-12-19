#!/usr/bin/env bash
# Run against an already booted disposable Android emulator, not a real phone.
set -Eeuo pipefail
apk="${1:?Pass a test-signed APK}"
adb="${ADB:-adb}"
serial="${ANDROID_SERIAL:?Set ANDROID_SERIAL to the emulator serial}"
[[ "$serial" == emulator-* ]]
a=("$adb" -s "$serial")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
diagnose(){
  local rc="$1" line="$2" command="$3"
  printf 'Android smoke failed at line %s (%s), exit %s\n' "$line" "$command" "$rc" >&2
  if [[ -s "$tmp/window.xml" ]]; then
    python3 - "$tmp/window.xml" <<'PYXML' >&2 || true
import sys, xml.etree.ElementTree as E
for node in E.parse(sys.argv[1]).iter("node"):
    if node.get("text") or node.get("content-desc"):
        print(node.get("text", ""), node.get("content-desc", ""))
PYXML
  fi
}
trap 'diagnose "$?" "$LINENO" "$BASH_COMMAND"' ERR
"${a[@]}" shell wm dismiss-keyguard
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
  "${a[@]}" shell settings put global "$scale" 0
done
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
  local x y i
  for i in $(seq 1 6); do
    if ui && read -r x y < <(python3 - "$tmp/window.xml" "$1" "${2:-}" 2>/dev/null <<'PY'
import re, sys, xml.etree.ElementTree as E
needle = sys.argv[2].casefold()
for e in E.parse(sys.argv[1]).iter("node"):
    if sys.argv[3] and e.get("class") != sys.argv[3]:
        continue
    if e.get("enabled") == "true" and needle in {(e.get(k) or "").casefold() for k in ("text", "content-desc")}:
        x, y, right, bottom = map(int, re.findall(r"\d+", e.get("bounds")))
        print((x + right) // 2, (y + bottom) // 2)
        break
else:
    sys.exit("Missing UI node: " + sys.argv[2])
PY
    ); then
      printf 'Tap: %s\n' "$1"
      "${a[@]}" shell input tap "$x" "$y"
      return
    fi
    sleep 1
  done
  printf 'No enabled UI node: %s\n' "$1" >&2
  return 1
}
wait_for_text(){
  local i
  for i in $(seq 1 6); do
    if ui && grep -qF -- "$1" "$tmp/window.xml"; then return; fi
    sleep 1
  done
  printf 'Expected UI text: %s\n' "$1" >&2
  return 1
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
open_menu_item(){
  local label="$1" n
  for n in 1 2 3; do
    if ui && grep -qF "text=\"$label\"" "$tmp/window.xml"; then
      tap "$label"
      return
    fi
    tap Menu
    if ui && grep -qF "text=\"$label\"" "$tmp/window.xml"; then
      tap "$label"
      return
    fi
  done
  printf 'Menu never showed: %s\n' "$label" >&2
  return 1
}
open_menu_item 'Device Support'
wait_for_results
grep -q 'content-desc="Sort by Profile' "$tmp/window.xml"
grep -q 'content-desc="Sort by Software' "$tmp/window.xml"
tap Filters
wait_for_text 'Filter device support'
tap Cancel
tap Refresh
wait_for_results refreshed
echo 'Passed Android UI: Device Support scan, table, filter dialog and refresh.'
"${a[@]}" shell input keyevent KEYCODE_BACK
open_menu_item 'About Keybound'
wait_for_text 'BSD 3-Clause'
tap Close
open_menu_item Settings
wait_for_text 'Remind me 24 hours after I mark a CSR as sent'
tap Done
echo 'Passed Android UI: About dialog and CSR reminder setting.'
tap '+ Add identity'
wait_for_text 'Certificate workbench'
if grep -q 'text="Organization (O)"' "$tmp/window.xml"; then
  echo 'Field picker visible before opening it' >&2; exit 1
fi
tap 'Add certificate field'
tap 'Organization (O)'
wait_for_text 'Remove Organization (O)'
tap 'About Organization (O)'
wait_for_text 'Organization (O)'
tap OK
tap 'Add certificate field'
wait_for_text 'DNS name'
if grep -Eq 'text="(Extensions|Serial number)"' "$tmp/window.xml"; then
  echo 'Section wrapper or issuer-only field exposed in CSR picker' >&2; exit 1
fi
tap 'DNS name'
wait_for_text 'Remove DNS name'
tap 'Add alternative name'
tap 'Email'
wait_for_text 'Remove Email'
tap 'Remove DNS name'
wait_for_text 'Remove Email'
tap 'Remove Email'
tap 'Remove Main name (CN)'
tap 'Add certificate field'
tap 'Main name (CN)'
tap Required # Hint uniquely identifies the actual CN input, not its separate label.
"${a[@]}" shell input text preview
wait_for_text 'text="preview"'
# UIAutomator can report button bounds under the visible software keyboard.
ime=$("${a[@]}" shell dumpsys input_method)
if grep -Eq 'mInputShown=true|mIsInputViewShown=true' <<< "$ime"; then
  "${a[@]}" shell input keyevent KEYCODE_BACK
fi
wait_for_text 'text="preview"'
tap Next
wait_for_text '2 of 3 · Hardware key'
tap Next
wait_for_text '3 of 3 · Review'
if grep -q 'View certificate structure' "$tmp/window.xml"; then
  echo 'Unexpected duplicate tree in Review' >&2; exit 1
fi
tap 'Self-sign on this device'
wait_for_text 'Expires after (days)'
tap Back
tap Cancel
echo 'Passed Android UI: fields-first selector, review, and self-signed expiry.'
