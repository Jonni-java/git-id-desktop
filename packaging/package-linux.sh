#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
WORKSPACE_ROOT="$(cd "$PROJECT_ROOT/.." && pwd)"
APP_VERSION="${APP_VERSION:-1.0.0}"
PKG_TYPE="${1:-deb}"

if [[ "$PKG_TYPE" != "deb" && "$PKG_TYPE" != "rpm" ]]; then
  echo "Usage: $0 [deb|rpm]" >&2
  exit 1
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
  echo "ERROR: JAVA_HOME must point to JDK 21." >&2
  exit 1
fi

JPACKAGE_BIN="$JAVA_HOME/bin/jpackage"
if [[ ! -x "$JPACKAGE_BIN" ]]; then
  echo "ERROR: jpackage not found at $JPACKAGE_BIN" >&2
  exit 1
fi

INPUT_DIR="$PROJECT_ROOT/gitid-ui/target/jpackage-input"
DIST_DIR="${DIST_DIR:-$WORKSPACE_ROOT}"

rm -f "$INPUT_DIR"/gitid-ui-*.jar 2>/dev/null || true

MVN_ARGS=(-DskipTests package)
if [[ -n "${GITID_UPDATE_GITEE:-}" ]]; then
  MVN_ARGS+=("-Dgitid.update.gitee=${GITID_UPDATE_GITEE}")
fi
if [[ -n "${GITID_UPDATE_GITHUB:-}" ]]; then
  MVN_ARGS+=("-Dgitid.update.github=${GITID_UPDATE_GITHUB}")
fi

cd "$PROJECT_ROOT"
./mvnw "${MVN_ARGS[@]}"

MAIN_JAR_PATH="$(ls "$INPUT_DIR"/gitid-ui-*.jar 2>/dev/null | head -n 1 || true)"
if [[ -z "$MAIN_JAR_PATH" ]]; then
  echo "ERROR: gitid-ui-*.jar not found in $INPUT_DIR" >&2
  exit 1
fi
MAIN_JAR="$(basename "$MAIN_JAR_PATH")"

mkdir -p "$DIST_DIR"

ICON_FILE="$PROJECT_ROOT/packaging/icons/gitid-512.png"
JPACKAGE_ARGS=(
  --type "$PKG_TYPE"
  --name "gitid-desktop"
  --app-version "$APP_VERSION"
  --vendor "Suncall"
  --description "GitID Desktop - Multi-Identity Isolation & Distribution"
  --input "$INPUT_DIR"
  --main-jar "$MAIN_JAR"
  --main-class "com.suncall.gitid.ui.GitIdLauncher"
  --dest "$DIST_DIR"
  --linux-shortcut
  --linux-menu-group "Development"
  --java-options "-Dfile.encoding=UTF-8"
)
if [[ -f "$ICON_FILE" ]]; then
  JPACKAGE_ARGS+=(--icon "$ICON_FILE")
fi

"$JPACKAGE_BIN" "${JPACKAGE_ARGS[@]}"

echo "Linux package created under: $DIST_DIR"
