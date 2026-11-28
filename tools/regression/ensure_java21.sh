# shellcheck shell=bash
# Resolve JDK 21 for regression harnesses (Compose/Kotlin 2.0 require 21).
ensure_java21() {
  if [[ -n "${JAVA_HOME:-}" ]] && [[ -x "$JAVA_HOME/bin/java" ]]; then
  if "$JAVA_HOME/bin/java" -version 2>&1 | grep -q '"21'; then
      return 0
    fi
  fi
  if command -v /usr/libexec/java_home >/dev/null 2>&1; then
    local jhome
    if jhome="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
      export JAVA_HOME="$jhome"
      return 0
    fi
  fi
  if [[ -d /opt/homebrew/opt/openjdk@21 ]]; then
    export JAVA_HOME="/opt/homebrew/opt/openjdk@21"
    return 0
  fi
  echo "FAILED: JDK 21 required; set JAVA_HOME or install openjdk@21." >&2
  return 1
}