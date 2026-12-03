[English](README-en.md) | [Chinese (zh)](README-zh.md)

# GitID Desktop Cross-Platform Packaging & Update Manifest Guide

Support Matrix:
- **Windows**: Windows 10 / Windows 11 (64-bit `win-x64`; Windows 7 / 8 not supported)
- **macOS**: macOS 12 Monterey or later (Apple Silicon `mac-arm64` / Intel `mac-x64`)
- **Linux**: Ubuntu / Debian (`.deb`) and RHEL / Fedora (`.rpm`) (`linux-x64`)

## Output Directory
Controlled via `DIST_DIR` (defaults to the parent directory `../` if unset):
- macOS runnable app or disk image: `GitID Desktop.app` (`--app-image-only`) or `GitID-Desktop-<version>-mac-<arm64|x64>.dmg`
- Windows installer: `GitID-Desktop-<version>-Win10-11-Setup.exe`
- Linux packages: `gitid-desktop_<version>_amd64.deb` or `.rpm`

## Build Commands (Set `JAVA_HOME` to JDK 21 first)
- **Run directly in dev mode**:
  ```bash
  bash run-dev.sh
  ```
- **macOS** (supports `GITID_UPDATE_GITEE` / `GITID_UPDATE_GITHUB` to inject built-in update feeds):
  ```bash
  bash packaging/package-macos.sh --app-image-only   # Build .app bundle
  bash packaging/package-macos.sh                    # Build .dmg image
  ```
- **Windows 10/11** (requires Inno Setup 6 `ISCC.exe`):
  ```powershell
  powershell -ExecutionPolicy Bypass -File packaging/package-windows.ps1
  ```
- **Linux** (requires `dpkg-deb` or `rpmbuild`):
  ```bash
  bash packaging/package-linux.sh deb
  ```

## Generating Remote Update Manifests (Dual GitHub / Gitee Feeds)

After publishing new installers, compute `SHA-256` digests for all artifacts and generate `update-manifest.json`:

```bash
bash packaging/generate-update-manifest.sh \
  --version 1.1.0 \
  --min-version 1.0.0 \
  --force-versions "1.0.0" \
  --gitee-repo "owner/gitid-desktop" \
  --github-repo "owner/gitid-desktop" \
  --changelog "Added: feature X|Fixed: issue Y" \
  --mac-arm64 ../GitID-Desktop-1.1.0-mac-arm64.dmg \
  --mac-x64 ../GitID-Desktop-1.1.0-mac-x64.dmg \
  --win-x64 ../GitID-Desktop-1.1.0-Win10-11-Setup.exe \
  --linux-x64 ../gitid-desktop_1.1.0_amd64.deb \
  --out update-manifest.json
```

Policy flags & built-in update feeds:
- `--min-version <semver>`: Clients older than this version receive a mandatory update prompt (cannot skip or dismiss).
- `--force-versions "1.0.1,1.0.2"`: Explicit comma-separated list of legacy versions requiring forced upgrade.
- Configuring built-in update sources (end users do not need to enter URLs manually):
  - Option 1: Set `<gitid.update.gitee>` and `<gitid.update.github>` under `<properties>` in the root `pom.xml` (`owner/repo` or direct URL to `update-manifest.json`).
  - Option 2: Inject at package time via environment variables `GITID_UPDATE_GITEE` / `GITID_UPDATE_GITHUB` or Maven flags `-Dgitid.update.gitee=...`.
- Upload the generated `update-manifest.json` to the `main` branch root (or target URL) and attach the platform installers to the matching Release.
