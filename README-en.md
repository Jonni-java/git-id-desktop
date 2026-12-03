[English](README-en.md) | [Chinese (zh)](README-zh.md) | [User Guide (en)](USER_GUIDE-en.md) | [User Guide (zh)](USER_GUIDE-zh.md)

# GitID Desktop

A local-first **Git identity isolation & multi-platform open-source distribution desktop app** created by **suncall** ([suncall.net](https://suncall.net)).

Keep your familiar IDE and terminal workflow (IntelliJ IDEA, VS Code, Terminal) completely unchanged while isolating SSH keys, personal access tokens, and commit emails per project directory — eliminating accidental work-to-personal leaks and cross-account push collisions.

## Documentation

- **Detailed User Guide (English)**: [USER_GUIDE-en.md](USER_GUIDE-en.md) (includes step-by-step PAT setup for 5 platforms and in-app PR/Issue inbox workflows)
- **Detailed User Guide (Chinese)**: [USER_GUIDE-zh.md](USER_GUIDE-zh.md)
- **Packaging & Release Guide**: [packaging/README-en.md](packaging/README-en.md) | [packaging/README-zh.md](packaging/README-zh.md)

## Key Capabilities

- **Multi-Account Vault & Physical SSH Isolation**: Supports `GitHub`, `Gitee`, `GitCode`, `GitLab`, and `Gitea`. Generates per-account `ed25519` keys, manages isolated `~/.ssh/config` host blocks (`IdentityAgent none` + `IdentitiesOnly yes`) and `known_hosts` fingerprints, and stores PATs encrypted in the OS keychain (macOS Keychain, Windows Credential Manager, Linux Secret Service).
- **Per-Repo Binding & Clone with Identity**: Writes only repository-local `git config --local` (never touches `--global`), switches `origin` to isolated SSH aliases, or clones new repos pre-bound.
- **Husky-Compatible `pre-push` Guard**: Verifies commit email and remote channel before every push and chains cleanly with existing `.git/hooks` or custom `core.hooksPath` setups.
- **1-Primary-N-Targets Multi-Platform Sync**: Configure 1 primary maintainer remote plus multiple secondary remotes (independent or read-only mirror) with lossless primary promotion, mirror `dry-run` preview, and branch-delete confirmation.
- **Unified PR / Issue Inbox**: Aggregates open PRs and Issues across platforms, sends identity-isolated comments, and pulls PRs locally with `--no-ff` author preservation before pushing everywhere.
- **Atomic Snapshots & Dual-Mode Uninstall**: Saves pre-edit snapshots for one-click rollback and supports both Keep-Local-Data and Purge-All-Data uninstall modes.
- **Modern UI, Built-in Bilingual Offline Manual & Remote Updates**: Includes 5 themes, follow-system appearance, reduced-motion mode, a 2-column rich offline manual viewer (`-zh` / `-en`), and dual-source GitHub/Gitee update checks verified with `SHA-256`.

## Supported Platforms

- **macOS**: macOS 12 Monterey or later (Apple Silicon `mac-arm64` / Intel `mac-x64`)
- **Windows**: Windows 10 / Windows 11 (64-bit `win-x64`)
- **Linux**: 64-bit desktop distributions (`.deb` / `.rpm`)

> [!NOTE]
> **First launch on macOS for unnotarized dev builds**: Development snapshot packages are not yet signed with an Apple Developer ID notarization certificate. After dragging **GitID Desktop.app** into Applications, run the command below once in Terminal if Gatekeeper warns:
> ```bash
> xattr -cr "/Applications/GitID Desktop.app"
> ```

## Local Development & Build

Prerequisites: **JDK 21 (LTS)** and local `git` / `ssh` binaries (uses the bundled Maven Wrapper; no pre-installed global Maven required).

```bash
# 1. Run full unit and integration test suite
./mvnw clean test

# 2. Compile all modules (gitid-core + gitid-ui)
./mvnw -DskipTests compile

# 3. Launch the desktop app (or run bash run-dev.sh)
./mvnw -pl gitid-ui -am javafx:run
```

## Packaging & Remote Releases

See [Packaging & Remote Update Manifest Guide](packaging/README-en.md) ([Chinese](packaging/README-zh.md)). Pushing a `v*` tag triggers GitHub Actions ([.github/workflows/release.yml](.github/workflows/release.yml)) to build macOS (`arm64` / `x64`), Windows (`x64`), and Linux (`x64`) installers along with `update-manifest.json`.

## License & Website

- Website: [https://suncall.net](https://suncall.net) (suncall)
- License: [Apache License 2.0](LICENSE)
- Bundled Open-Source Fonts: `Noto Sans SC` & `JetBrains Mono` (licensed under `SIL Open Font License 1.1`, see [OFL-LICENSE.txt](gitid-ui/src/main/resources/fonts/OFL-LICENSE.txt))
