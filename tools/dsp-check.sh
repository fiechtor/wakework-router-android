#!/usr/bin/env bash
# Read-only check for Qualcomm low-power wake-word support (issue #12).
# Loads nothing, changes no setting, installs nothing. See docs/hardware-wake-word.md.
#
# Usage: tools/dsp-check.sh [adb-serial]
# The output names apps installed on the phone. Keep it off public issues.
set -u

ADB=(adb)
[ $# -gt 0 ] && ADB=(adb -s "$1")
"${ADB[@]}" get-state >/dev/null 2>&1 || { echo "No single authorised device. Pass the serial from 'adb devices'." >&2; exit 1; }

sh_() { "${ADB[@]}" shell "$1" 2>&1 | tr -d '\r'; }
# Same, but says so when nothing comes back.
show() {
  local out
  out=$(sh_ "$1")
  if [ -n "${out//[[:space:]]/}" ]; then printf '%s\n' "$out"; else echo "(nothing found)"; fi
}
section() { printf '\n== %s\n' "$1"; }

# found | missing | cannot tell
file_state() {
  local out
  out=$(sh_ "ls -d $1")
  case "$out" in
    "$1") echo "found" ;;
    *"No such file"*) echo "missing" ;;
    *) echo "cannot tell ($out)" ;;
  esac
}

section "Device"
for p in ro.product.model ro.soc.manufacturer ro.soc.model ro.build.version.release ro.build.version.sdk ro.build.display.id; do
  printf '%s=%s\n' "$p" "$(sh_ "getprop $p")"
done

# The paths differ between vendors, so try each library directory.
section "Qualcomm libraries"
for lib in liblistenjni.qti.so libcapiv2udk7vendor.so; do
  result="missing from all four library directories"
  for dir in /system_ext/lib64 /vendor/lib64 /odm/lib64 /system/lib64; do
    case "$(file_state "$dir/$lib")" in
      found) result="found in $dir"; break ;;
      cannot*) result="cannot tell ($dir not readable)" ;;
    esac
  done
  printf '%s: %s\n' "$lib" "$result"
done

section "Audio HAL voice trigger config (QC_VOICE_UI and its vendor UUID)"
configs=$(sh_ "find /vendor/etc /odm/etc -name '*resourcemanager*.xml' 2>/dev/null")
if [ -z "$configs" ]; then
  echo "cannot tell (no audio config file found)"
else
  for f in $configs; do
    out=$(sh_ "grep -ciE 'QC_VOICE_UI|68ab2d40' '$f'")
    case "$out" in
      0) echo "$f: no match" ;;
      *[!0-9]*) echo "$f: cannot tell ($out)" ;;
      *) echo "$f: $out matching lines" ;;
    esac
  done
fi

section "Keyword training language model (default.lm) and stock models"
show "find /vendor/etc/ /odm/etc/ /system_ext/etc/ /product/etc/ \\( -name 'default.lm' -o -name '*.uim' \\) 2>/dev/null"

section "Qualcomm voice packages"
show "pm list packages -f | grep -iE 'qualcomm.*(sva|voice)|quicinc.*voice|voiceactivation'"

section "Shizuku"
show "pm list packages | grep -i shizuku"

section "Current assistant (would be replaced while armed)"
show "cmd role get-role-holders android.app.role.ASSISTANT; settings get secure voice_interaction_service"

section "Sound trigger modules (capacity and engine properties)"
sh_ "dumpsys soundtrigger_middleware | head -n 80"

section "Apps holding the microphone now"
show "dumpsys media.audio_policy | grep -A3 'AudioRecord Clients'"
