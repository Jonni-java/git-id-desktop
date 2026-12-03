[简体中文](README-zh.md) | [English](README-en.md)

# GitID Desktop 跨平台安装包构建说明

支持矩阵：
- **Windows**：Windows 10 / Windows 11（64 位 `win-x64`，不支持 Windows 7 / 8）
- **macOS**：macOS 12 Monterey 及以上（Apple Silicon `mac-arm64` / Intel `mac-x64`）
- **Linux**：Ubuntu / Debian (`.deb`) 与 RHEL / Fedora (`.rpm`)（`linux-x64`）

## 输出路径
默认通过 `DIST_DIR`（未指定时默认输出至上级工作区根目录 `../`）：
- macOS 可运行应用：`GitID Desktop.app`（`--app-image-only`）或无空格架构包 `GitID-Desktop-<版本>-mac-<arm64|x64>.dmg`
- Windows 安装包：`GitID-Desktop-<版本>-Win10-11-Setup.exe`
- Linux 安装包：`gitid-desktop_<版本>_amd64.deb` 或 `.rpm`

## 构建命令（需先设置 `JAVA_HOME` 指向 JDK 21）
- **开发模式直接运行**：
  ```bash
  bash run-dev.sh
  ```
- **macOS**（支持传入 `GITID_UPDATE_GITEE` / `GITID_UPDATE_GITHUB` 注入内置更新源）：
  ```bash
  bash packaging/package-macos.sh --app-image-only   # 生成 .app
  bash packaging/package-macos.sh                    # 生成无空格 .dmg 镜像
  ```
- **Windows 10/11**（需安装 Inno Setup 6 `ISCC.exe`）：
  ```powershell
  powershell -ExecutionPolicy Bypass -File packaging/package-windows.ps1
  ```
- **Linux**（需安装 `dpkg-deb` 或 `rpmbuild`）：
  ```bash
  bash packaging/package-linux.sh deb
  ```

## 远程更新清单生成（GitHub / Gitee 双源）

发布新版本安装包后，可使用脚本一键计算各平台安装包 `SHA-256` 并生成供客户端检查的 `update-manifest.json`：

```bash
bash packaging/generate-update-manifest.sh \
  --version 1.1.0 \
  --min-version 1.0.0 \
  --force-versions "1.0.0" \
  --gitee-repo "owner/gitid-desktop" \
  --github-repo "owner/gitid-desktop" \
  --changelog "新增：某特性|修复：某问题" \
  --mac-arm64 ../GitID-Desktop-1.1.0-mac-arm64.dmg \
  --mac-x64 ../GitID-Desktop-1.1.0-mac-x64.dmg \
  --win-x64 ../GitID-Desktop-1.1.0-Win10-11-Setup.exe \
  --linux-x64 ../gitid-desktop_1.1.0_amd64.deb \
  --out update-manifest.json
```

常用策略与内置更新源说明：
- `--min-version <semver>`：低于该版本的客户端将收到**强制更新**提示（无法跳过或关闭弹窗）。
- `--force-versions "1.0.1,1.0.2"`：精准指定需要强制升级的历史版本列表。
- 内置更新源配置（终端用户无需在界面手动填写）：
  - 方式一：在根目录 `pom.xml` 的 `<properties>` 中填入 `<gitid.update.gitee>` 与 `<gitid.update.github>`（支持 `owner/repo` 或 `update-manifest.json` 直链）；
  - 方式二：打包时通过环境变量 `GITID_UPDATE_GITEE` / `GITID_UPDATE_GITHUB` 或 Maven 参数 `-Dgitid.update.gitee=...` 自动注入。
- 将生成的 `update-manifest.json` 上传至对应仓库的 `main` 分支根目录（或直链指向的位置），各平台安装包上传至对应 Release 资产目录即可生效。
