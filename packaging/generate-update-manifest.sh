#!/usr/bin/env bash
set -euo pipefail

# Generates update-manifest.json with SHA-256 digests for Gitee & GitHub Releases.
# Supports mac-arm64, mac-x64, win-x64, and linux-x64 package assets.
# Example:
#   bash packaging/generate-update-manifest.sh \
#     --version 1.2.0 --min-version 1.1.0 --force-versions "1.0.0" \
#     --gitee-repo "yourname/gitid-desktop" --github-repo "yourname/gitid-desktop" \
#     --changelog "新增：某功能|修复：某问题" \
#     --mac-arm64 dist/GitID-Desktop-1.2.0-mac-arm64.dmg \
#     --mac-x64 dist/GitID-Desktop-1.2.0-mac-x64.dmg \
#     --win-x64 dist/GitID-Desktop-1.2.0-Win10-11-Setup.exe \
#     --linux-x64 dist/gitid-desktop_1.2.0_amd64.deb

VERSION=""
MIN_VERSION=""
FORCE_VERSIONS=""
GITEE_REPO=""
GITHUB_REPO=""
CHANGELOG_PIPE="常规功能优化与问题修复"
MAC_ARM64_FILE=""
MAC_X64_FILE=""
WIN_X64_FILE=""
LINUX_X64_FILE=""
OUT_FILE="update-manifest.json"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --version) VERSION="$2"; shift 2 ;;
    --min-version) MIN_VERSION="$2"; shift 2 ;;
    --force-versions) FORCE_VERSIONS="$2"; shift 2 ;;
    --gitee-repo) GITEE_REPO="$2"; shift 2 ;;
    --github-repo) GITHUB_REPO="$2"; shift 2 ;;
    --changelog) CHANGELOG_PIPE="$2"; shift 2 ;;
    --mac-arm64) MAC_ARM64_FILE="$2"; shift 2 ;;
    --mac-x64) MAC_X64_FILE="$2"; shift 2 ;;
    --win-x64) WIN_X64_FILE="$2"; shift 2 ;;
    --linux-x64) LINUX_X64_FILE="$2"; shift 2 ;;
    --out) OUT_FILE="$2"; shift 2 ;;
    *) echo "Unknown arg: $1" >&2; exit 1 ;;
  esac
done

if [[ -z "$VERSION" ]]; then
  echo "ERROR: --version is required (e.g. 1.2.0)" >&2
  exit 1
fi

sha256_of() {
  local f="$1"
  if [[ -z "$f" || ! -f "$f" ]]; then
    echo ""
    return
  fi
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$f" | awk '{print $1}'
  else
    sha256sum "$f" | awk '{print $1}'
  fi
}

name_of() {
  local f="$1"
  if [[ -z "$f" ]]; then
    echo ""
  else
    basename "$f"
  fi
}

python3 - "$VERSION" "$MIN_VERSION" "$FORCE_VERSIONS" "$GITEE_REPO" "$GITHUB_REPO" "$CHANGELOG_PIPE" \
  "$(sha256_of "$MAC_ARM64_FILE")" "$(name_of "$MAC_ARM64_FILE")" \
  "$(sha256_of "$MAC_X64_FILE")" "$(name_of "$MAC_X64_FILE")" \
  "$(sha256_of "$WIN_X64_FILE")" "$(name_of "$WIN_X64_FILE")" \
  "$(sha256_of "$LINUX_X64_FILE")" "$(name_of "$LINUX_X64_FILE")" \
  "$OUT_FILE" << 'PY'
import json, sys
from datetime import date

(ver, min_ver, force_csv, gitee_repo, github_repo, changelog_pipe,
 mac_arm64_sha, mac_arm64_name,
 mac_x64_sha, mac_x64_name,
 win_x64_sha, win_x64_name,
 linux_x64_sha, linux_x64_name,
 out_file) = sys.argv[1:]

force_list = [v.strip() for v in force_csv.split(",") if v.strip()]
changelog = [c.strip() for c in changelog_pipe.split("|") if c.strip()]

release_urls = {}
if gitee_repo:
    release_urls["gitee"] = f"https://gitee.com/{gitee_repo}/releases/tag/v{ver}"
if github_repo:
    release_urls["github"] = f"https://github.com/{github_repo}/releases/tag/v{ver}"

def pkg_entry(filename, sha):
    return {
        "urlGitee": f"https://gitee.com/{gitee_repo}/releases/download/v{ver}/{filename}" if gitee_repo else "",
        "urlGithub": f"https://github.com/{github_repo}/releases/download/v{ver}/{filename}" if github_repo else "",
        "sha256": sha,
    }

packages = {}
for key, sha, fname in [
    ("mac-arm64", mac_arm64_sha, mac_arm64_name),
    ("mac-x64", mac_x64_sha, mac_x64_name),
    ("win-x64", win_x64_sha, win_x64_name),
    ("linux-x64", linux_x64_sha, linux_x64_name),
]:
    if fname:
        packages[key] = pkg_entry(fname, sha)

manifest = {
    "latestVersion": ver,
    "minSupportedVersion": min_ver,
    "forceUpdateVersions": force_list,
    "releaseDate": date.today().isoformat(),
    "releaseNotesUrl": release_urls,
    "changelog": changelog,
    "packages": packages,
}

with open(out_file, "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, indent=2)
    f.write("\n")

print(f"Generated {out_file} for v{ver} ({len(packages)} platform asset(s))")
PY
