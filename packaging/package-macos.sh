#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
WORKSPACE_ROOT="$(cd "$PROJECT_ROOT/.." && pwd)"
APP_VERSION="${APP_VERSION:-1.0.0}"
PACKAGE_TYPE="dmg"

if [[ "${1:-}" == "--app-image-only" ]]; then
  PACKAGE_TYPE="app-image"
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
  echo "ERROR: JAVA_HOME must point to JDK 21." >&2
  exit 1
fi

JPACKAGE_BIN="$JAVA_HOME/bin/jpackage"
JLINK_BIN="$JAVA_HOME/bin/jlink"
if [[ ! -x "$JPACKAGE_BIN" ]]; then
  echo "ERROR: jpackage not found at $JPACKAGE_BIN" >&2
  exit 1
fi
if [[ ! -x "$JLINK_BIN" ]]; then
  echo "ERROR: jlink not found at $JLINK_BIN" >&2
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

ARCH_RAW="$(uname -m)"
if [[ "$ARCH_RAW" == "arm64" || "$ARCH_RAW" == "aarch64" ]]; then
  ARCH_KEY="arm64"
else
  ARCH_KEY="x64"
fi

# Stage outside Desktop with trimmed runtime & xattrs stripped so macOS codesign succeeds cleanly.
STAGE_ROOT="$(mktemp -d /tmp/gitid-jpackage-XXXXXX)"
trap 'rm -rf "$STAGE_ROOT"' EXIT
STAGE_INPUT="$STAGE_ROOT/input"
STAGE_RUNTIME="$STAGE_ROOT/runtime"
STAGE_OUT="$STAGE_ROOT/out"
STAGE_TEMP="$STAGE_ROOT/temp"
mkdir -p "$STAGE_INPUT" "$STAGE_OUT" "$STAGE_TEMP"
cp -R "$INPUT_DIR/"* "$STAGE_INPUT/"

python3 "$SCRIPT_DIR/trim-native-jars.py" "$STAGE_INPUT" "mac-${ARCH_KEY}"

JLINK_MODULES="java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.scripting,java.security.jgss,java.sql,java.xml,jdk.charsets,jdk.crypto.ec,jdk.crypto.cryptoki,jdk.jfr,jdk.unsupported,jdk.zipfs"
"$JLINK_BIN" \
  --add-modules "$JLINK_MODULES" \
  --strip-debug \
  --no-header-files \
  --no-man-pages \
  --compress=zip-6 \
  --output "$STAGE_RUNTIME"

xattr -cr "$STAGE_ROOT" 2>/dev/null || true

ICON_FILE="$PROJECT_ROOT/packaging/icons/gitid.icns"
JPACKAGE_ARGS=(
  --type "$PACKAGE_TYPE"
  --name "GitID Desktop"
  --app-version "$APP_VERSION"
  --vendor "Suncall"
  --description "GitID Desktop - Multi-Identity Isolation & Distribution"
  --input "$STAGE_INPUT"
  --runtime-image "$STAGE_RUNTIME"
  --main-jar "$MAIN_JAR"
  --main-class "com.suncall.gitid.ui.GitIdLauncher"
  --temp "$STAGE_TEMP"
  --dest "$STAGE_OUT"
  --mac-package-identifier "com.suncall.gitid"
  --mac-package-name "GitID Desktop"
  --java-options "-Dfile.encoding=UTF-8"
)
if [[ -f "$ICON_FILE" ]]; then
  JPACKAGE_ARGS+=(--icon "$ICON_FILE")
fi

"$JPACKAGE_BIN" "${JPACKAGE_ARGS[@]}"

if [[ "$PACKAGE_TYPE" == "dmg" && -f "$STAGE_OUT/GitID Desktop-${APP_VERSION}.dmg" ]]; then
  mv "$STAGE_OUT/GitID Desktop-${APP_VERSION}.dmg" \
     "$STAGE_OUT/GitID-Desktop-${APP_VERSION}-mac-${ARCH_KEY}.dmg"
fi

mkdir -p "$DIST_DIR"
ditto "$STAGE_OUT" "$DIST_DIR"
if [[ -d "$DIST_DIR/GitID Desktop.app" ]]; then
  xattr -cr "$DIST_DIR/GitID Desktop.app" 2>/dev/null || true
fi

echo "macOS package output placed in: $DIST_DIR"
