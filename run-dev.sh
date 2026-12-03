#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

if [[ -z "${JAVA_HOME:-}" ]]; then
  CANDIDATE="$HOME/.sdkman/candidates/java/21.0.13.1+2-tem"
  if [[ -d "$CANDIDATE" ]]; then
    export JAVA_HOME="$CANDIDATE"
  fi
fi

exec ./mvnw -pl gitid-ui -am javafx:run
