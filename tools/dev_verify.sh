#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ANDROID_DIR="$ROOT/android"
APK="$ANDROID_DIR/app/build/outputs/apk/debug/app-debug.apk"

export_java() {
  if command -v /usr/libexec/java_home >/dev/null 2>&1; then
    if jhome="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
      export JAVA_HOME="$jhome"
      return 0
    fi
  fi
  if [[ -d /opt/homebrew/opt/openjdk@21 ]]; then
    export JAVA_HOME="/opt/homebrew/opt/openjdk@21"
    return 0
  fi
  echo "FAILED: JDK 21 not found (/usr/libexec/java_home -v 21 or /opt/homebrew/opt/openjdk@21)." >&2
  exit 1
}

pick_device() {
  local prefer_emulator="${SUJIAN_PREFER_EMULATOR:-}"
  local line serial state
  local emulator=""
  local wireless=""
  local wired=""
  while IFS= read -r line; do
    [[ -z "$line" ]] && continue
    serial="${line%%[[:space:]]*}"
    state="${line##*[[:space:]]}"
    [[ "$state" != "device" ]] && continue
    if [[ "$serial" == emulator-* ]]; then
      emulator="$serial"
    elif [[ "$serial" == *:* ]]; then
      wireless="$serial"
    else
      wired="$serial"
    fi
  done < <(adb devices 2>/dev/null | tail -n +2)
  if [[ -n "$prefer_emulator" && -n "$emulator" ]]; then
    echo "$emulator"
  elif [[ -n "$wireless" ]]; then
    echo "$wireless"
  elif [[ -n "$wired" ]]; then
    echo "$wired"
  elif [[ -n "$emulator" ]]; then
    echo "$emulator"
  fi
}

cmd_runtime() {
  (cd "$ROOT" && python3 tools/android_runtime.py "$@")
}

cmd_quick() {
  (cd "$ROOT" && python3 tools/check.py quick)
}

cmd_check() {
  local offline=""
  local runtime=""
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --offline) offline="--offline" ;;
      --runtime) runtime="--runtime" ;;
      *) echo "Unknown check flag: $1" >&2; exit 1 ;;
    esac
    shift
  done
  (cd "$ROOT" && python3 tools/delivery.py $offline $runtime)
}

cmd_install() {
  local serial
  serial="$(pick_device || true)"
  if [[ -z "$serial" ]]; then
    echo "FAILED: no adb device in 'device' state; connect a device or enable wireless debugging." >&2
    exit 1
  fi
  if [[ ! -f "$APK" ]]; then
    echo "FAILED: missing $APK; run: bash tools/dev_verify.sh check" >&2
    exit 1
  fi
  adb -s "$serial" install -r "$APK"
}

cmd_logcat() {
  local mode="${1:-}"
  local serial
  serial="$(pick_device || true)"
  if [[ -z "$serial" ]]; then
    echo "FAILED: no adb device in 'device' state." >&2
    exit 1
  fi
  case "$mode" in
    clear)
      adb -s "$serial" logcat -c
      ;;
    dump)
      adb -s "$serial" logcat -d -v threadtime \
        | grep -E 'SujianDistill|AttachmentImage|AndroidRuntime' \
        | sed -E 's/(api[_-]?key|token|password|authorization)=[^[:space:]]+/\1=***REDACTED***/Ig'
      ;;
    *)
      echo "Usage: bash tools/dev_verify.sh logcat [clear|dump]" >&2
      exit 1
      ;;
  esac
}

cmd_screencap() {
  local out="${1:-/tmp/sujian_screen.png}"
  case "$out" in
    "$ROOT"/*) echo "FAILED: refuse to write screencap inside the repo ($out)." >&2; exit 1 ;;
  esac
  local serial
  serial="$(pick_device || true)"
  if [[ -z "$serial" ]]; then
    echo "FAILED: no adb device in 'device' state." >&2
    exit 1
  fi
  adb -s "$serial" exec-out screencap -p >"$out"
  echo "Screencap: $out"
}

usage() {
  cat <<'EOF'
Usage:
  bash tools/dev_verify.sh quick
  bash tools/dev_verify.sh check [--offline] [--runtime]
  bash tools/dev_verify.sh runtime ...           # android_runtime.py (BuguSmoke emulator only)
  bash tools/dev_verify.sh install             # requires ADB device; APK from check
  bash tools/dev_verify.sh logcat clear|dump
  bash tools/dev_verify.sh screencap [output_path]

Isolated copy baseline (release-style): python3 tools/check.py baseline
Formal check does not start an emulator unless --runtime is passed.
EOF
}

main() {
  local cmd="${1:-}"
  shift || true
  case "$cmd" in
    quick) cmd_quick "$@" ;;
    check) cmd_check "$@" ;;
    runtime) shift; cmd_runtime "$@" ;;
    install) cmd_install ;;
    logcat) cmd_logcat "$@" ;;
    screencap) cmd_screencap "$@" ;;
    *) usage; exit 1 ;;
  esac
}

main "$@"