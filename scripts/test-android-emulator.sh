#!/usr/bin/env bash
# Run against an already booted disposable Android emulator, not a real phone.
set -Eeuo pipefail
python3 "$(dirname "$0")/../tests/verify-theme-contrast.py"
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
for scale in window_animation_scale transition_animation_scale; do
  "${a[@]}" shell settings put global "$scale" 0
done
"${a[@]}" shell settings put global animator_duration_scale 1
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
# The public CI log must not contain unencrypted preview images. Only disposable
# emulator fixtures are captured; the existing preview recipient can decrypt them.
screenshot(){
  local name="$1" cert
  cert="$(dirname "$(realpath "$0")")/preview-screenshot-recipient.pem"
  [[ "$name" =~ ^[a-z-]+$ ]]
  "${a[@]}" exec-out screencap -p > "$tmp/$name.png"
  openssl cms -encrypt -binary -aes-256-gcm -outform DER \
      -recip "$cert" -keyopt rsa_padding_mode:oaep -keyopt rsa_oaep_md:sha256 \
      -in "$tmp/$name.png" -out "$tmp/$name.cms"
  printf 'KB_SCREENSHOT_BEGIN %s\n' "$name"
  base64 -w 2048 "$tmp/$name.cms" | sed 's/^/KB_SCREENSHOT_DATA /'
  printf 'KB_SCREENSHOT_END %s\n' "$name"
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
wait_for_text 'Hardware-bound client identities'
if grep -qF 'P-256 is broken.' "$tmp/window.xml"; then
  echo 'P-256 warning leaked outside the key picker' >&2; exit 1
fi
# Exercise sensor sampling and shader motion before turning off animations for
# the remaining deterministic UI assertions. Emulators without a sensor may
# still exercise the static rendering path.
if "${a[@]}" emu sensor status | grep -qi 'acceleration'; then
  "${a[@]}" emu sensor set acceleration 3:7:6 >/dev/null
  sleep 2
  "${a[@]}" logcat -d -s KeyboundGlass > "$tmp/glass-motion.log"
  grep -Fq 'Orientation lighting sensor active' "$tmp/glass-motion.log" || { cat "$tmp/glass-motion.log"; exit 1; }
  grep -Fq 'AGSL orientation lighting applied' "$tmp/glass-motion.log" || { cat "$tmp/glass-motion.log"; exit 1; }
  grep -Fq 'Canvas rose orientation applied' "$tmp/glass-motion.log" || { cat "$tmp/glass-motion.log"; exit 1; }
  echo 'Passed orientation-responsive glass lighting and rose window.'
fi
screenshot home
"${a[@]}" shell settings put global animator_duration_scale 0
if [[ "$("${a[@]}" shell getprop ro.build.version.sdk | tr -d '\r')" -ge 33 ]]; then
  "${a[@]}" logcat -d -s KeyboundGlass > "$tmp/glass.log"
  grep -Fq 'AGSL lighting rendered on accelerated Canvas' "$tmp/glass.log" || { cat "$tmp/glass.log"; exit 1; }
  grep -Fq 'Canvas luminous rose rendered' "$tmp/glass.log" || { cat "$tmp/glass.log"; exit 1; }
  if grep -Fq 'AGSL unavailable' "$tmp/glass.log"; then cat "$tmp/glass.log"; exit 1; fi
fi
tap Menu
wait_for_text 'Device Support'
screenshot menu
open_menu_item 'Device Support'
wait_for_results
grep -q 'content-desc="Sort by Profile' "$tmp/window.xml"
grep -q 'content-desc="Sort by Software' "$tmp/window.xml"
grep -q 'content-desc="Sort by StrongBox' "$tmp/window.xml"
grep -qF '✓ Pass' "$tmp/window.xml"
grep -qF '× Fail' "$tmp/window.xml"
grep -qF '· Not run' "$tmp/window.xml"
screenshot device-support
tap "Show test results for RSA-2048 · PKCS#1"
wait_for_text "TEE ·"
screenshot rsa-light
tap OK
tap Filters
wait_for_text 'Filter device support'
screenshot device-filters
wait_for_text 'text="EC"'
tap EC android.widget.CheckBox
tap RSA android.widget.CheckBox
screenshot filter-dropdown
tap Apply
wait_for_text 'Filters (1)'
visible_profiles(){
  ui
  python3 - "$tmp/window.xml" <<'PYXML'
import re, sys, xml.etree.ElementTree as E
for node in E.parse(sys.argv[1]).iter("node"):
    m=re.fullmatch(r"(\d+) of (\d+) profiles",node.get("text") or "")
    if m:
        print(m.group(1))
        break
else:
    sys.exit("Missing filtered profile count")
PYXML
}
union_count=$(visible_profiles)
tap 'Filters (1)'
wait_for_text 'text="EC"'
python3 - "$tmp/window.xml" <<'PYXML'
import sys, xml.etree.ElementTree as E
nodes={n.get("text"):n for n in E.parse(sys.argv[1]).iter("node") if n.get("class")=="android.widget.CheckBox"}
assert nodes["EC"].get("checked")=="true" and nodes["RSA"].get("checked")=="true", "Multi-select choices did not persist"
PYXML
tap RSA android.widget.CheckBox
tap Apply
wait_for_text 'Filters (1)'
ec_count=$(visible_profiles)
test "$union_count" -gt "$ec_count" && test "$ec_count" -gt 0
screenshot ec-light
tap 'Filters (1)'
tap 'Clear filters'
tap Filters
tap 'PQ category filter'
wait_for_text 'Post-quantum public key'
tap 'Post-quantum public key' android.widget.CheckBox
tap Apply
wait_for_text 'Filters (1)'
screenshot pq-light
tap 'Filters (1)'
tap 'Clear filters'
tap Refresh
wait_for_results refreshed
echo 'Passed Android UI: Device Support scan, table, filter dialog and refresh.'
"${a[@]}" shell input keyevent KEYCODE_BACK
open_menu_item 'About Keybound'
wait_for_text 'BSD 3-Clause'
screenshot about
tap Close
open_menu_item Settings
wait_for_text 'Remind me 24 hours after I mark a CSR as sent'
screenshot settings
tap Done
echo 'Passed Android UI: About dialog and CSR reminder setting.'
tap '+ Add identity'
wait_for_text 'Certificate workbench'
wait_for_text 'Self-sign on this device'
screenshot certificate-wizard
tap 'Self-sign on this device'
wait_for_text 'Issuer settings'
wait_for_text 'Serial number (hex)'
wait_for_text 'Valid from (UTC)'
tap 'Request from a certificate authority (CSR)'
ui
if grep -Fq 'text="Issuer settings"' "$tmp/window.xml"; then
  echo 'Issuer settings visible in CSR mode' >&2; exit 1
fi
tap Next
wait_for_text 'Enter a main name.'
tap 'Remove Main name (CN)'
tap Next
wait_for_text 'Remove Main name (CN)'
wait_for_text 'Enter a main name.'
tap Required
"${a[@]}" shell input text preview
wait_for_text 'text="preview"'
hide_ime(){
  local ime
  ime=$("${a[@]}" shell dumpsys input_method)
  if grep -Eq 'mInputShown=true|mIsInputViewShown=true' <<< "$ime"; then
    "${a[@]}" shell input keyevent KEYCODE_BACK
  fi
}
hide_ime
screenshot technical-input
tap 'Add a name or identity'
wait_for_text 'DNS name'
screenshot field-menu
if grep -Eq 'text="(Extensions|Serial number|Alternative names \(SAN\)|Organization \(O\))"' "$tmp/window.xml"; then
  echo 'Unexpected nesting, attributes, or issuer-only field in identity picker' >&2; exit 1
fi
tap 'DNS name'
tap host.example.com
"${a[@]}" shell input text first.example.com
hide_ime
tap 'Add a name or identity'
tap 'DNS name'
tap host.example.com
"${a[@]}" shell input text second.example.com
hide_ime
tap 'Remove DNS name'
wait_for_text 'text="second.example.com"'
tap 'Remove DNS name'
# Certificate usage values must be editable independently, and persisted into Review.
if ! ui || ! grep -q 'content-desc="Choose Key usage"' "$tmp/window.xml"; then
  read -r width height < <("${a[@]}" shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+' | tr x ' ')
  "${a[@]}" shell input swipe "$((width/2))" "$((height*3/4))" "$((width/2))" "$((height/3))" 350
fi
tap 'Choose Key usage'
wait_for_text 'Key encipherment'
screenshot key-usage
tap 'Key encipherment'
tap Apply
# The enlarged text-free rose and serif metrics can place the second
# selector below the fold. Scroll the actual wizard as a user would;
# still require the real control and verify its contents and persistence.
for attempt in 1 2 3; do
  if ui && grep -q 'content-desc="Choose Extended key usage"' "$tmp/window.xml"; then break; fi
  read -r width height < <("${a[@]}" shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+' | tr x ' ')
  "${a[@]}" shell input swipe "$((width/2))" "$((height*3/4))" "$((width/2))" "$((height/3))" 350
done
tap 'Choose Extended key usage'
wait_for_text 'TLS server authentication'
tap 'TLS server authentication'
tap Apply
tap Next
wait_for_text '2 of 3 · Hardware key'
if grep -qF 'P-256 is broken.' "$tmp/window.xml"; then
  echo 'P-256 warning leaked into hardware-key form' >&2; exit 1
fi
screenshot hardware-key
# Picker must carry the warning even if the disposable emulator has no
# eligible hardware-backed signing profile. Locate the visible key button.
key_label="$(python3 - "$tmp/window.xml" <<'PYXML'
import sys, xml.etree.ElementTree as E
for node in E.parse(sys.argv[1]).iter("node"):
    if node.get("class")=="android.widget.Button" and (node.get("text") or "").endswith("▾"):
        label=node.get("text")
        if " · " in label:
            print(label)
            break
else:
    sys.exit("Missing key selection button")
PYXML
)"
tap "$key_label"
wait_for_text 'Choose a signing key'
wait_for_text 'P-256 is broken.'
screenshot key-picker
tap Cancel
wait_for_text '2 of 3 · Hardware key'
if grep -qF 'P-256 is broken.' "$tmp/window.xml"; then
  echo 'P-256 warning leaked after picker dismissal' >&2; exit 1
fi
tap Next
wait_for_text '3 of 3 · Review'
wait_for_text 'Digital signature, Key encipherment'
wait_for_text 'TLS client authentication, TLS server authentication'
if grep -q 'View certificate structure' "$tmp/window.xml"; then
  echo 'Unexpected duplicate tree in Review' >&2; exit 1
fi
tap Cancel
echo 'Passed Android UI: issuance choice, CN recovery, repeatable names, and client usage review.'
"${a[@]}" logcat -d -s KeyboundGlass > "$tmp/glass.log"
if grep -Fq 'AGSL unavailable' "$tmp/glass.log"; then cat "$tmp/glass.log"; exit 1; fi
echo 'Passed accelerated stained-glass shader checks.'
