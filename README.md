[简体中文](README-zh.md) | [English](README-en.md) | [中文操作手册](USER_GUIDE-zh.md) | [English User Guide](USER_GUIDE-en.md)

# GitID Desktop

由 **日出来电 · suncall**（[suncall.net](https://suncall.net)）出品的纯本地 **Git 身份隔离与跨平台开源分发工具**。

在不改动日常 IDE（IntelliJ IDEA / VS Code / Terminal）开发习惯的前提下，按项目目录隔离账号身份、密钥与提交邮箱，从根源避免「公司号误推开源库 / 个人邮箱污染公司提交」。

## 文档导航

- 📘 **详细操作手册（中文版）**：[USER_GUIDE-zh.md](USER_GUIDE-zh.md)（含 5 大平台 PAT 令牌获取与软件内收发 PR 全流程）
- 📗 **详细操作手册（英文版）**：[USER_GUIDE-en.md](USER_GUIDE-en.md)
- 📦 **跨平台打包与发版指南**：[packaging/README-zh.md](packaging/README-zh.md) | [packaging/README-en.md](packaging/README-en.md)

## 核心能力

- **多账号库与 SSH 物理隔离**：支持 `GitHub`、`Gitee`、`GitCode`、`GitLab`、`Gitea`；一键生成独立 `ed25519` 密钥、托管 `~/.ssh/config`（显式声明 `IdentityAgent none` + `IdentitiesOnly yes`）与 `known_hosts` 主机指纹，令牌加密存入系统原生密码保险箱（macOS Keychain / Windows Credential Manager / Linux Secret Service）。
- **项目目录绑定 & 带身份克隆**：仅写仓库局部 `git config --local`（绝不修改全局 `--global`），支持一键将 `origin` 切换为专属隔离通道，或选好身份直接克隆新项目。
- **pre-push 防推错保护锁**：推送前自动校验局部邮箱与远端通道，并串联兼容已有 Hook（支持 `.git/hooks` 及 Husky 等自定义 `core.hooksPath`）。
- **1 主 N 从多平台一键分发**：单个仓库可配置 1 个主维护平台 + 多个从平台（独立维护 / 镜像只读），支持无损切主、镜像 `dry-run` 预演及删分支二次确认。
- **多平台 PR / Issue 收件箱**：统一拉取各平台 PR/Issue 动态，使用隔离身份评论或拉回本地保留原作者署名合并后全平台分发。
- **后悔药（配置快照）与双模式卸载**：每次改写 SSH 或保护锁均留存原子快照，可随时一键回滚；卸载支持「保留本地数据」与「彻底清除」双模式。
- **现代交互、软件内双语离线手册与远程更新**：内置 5 套配色主题（含跟随系统与减弱动效）、左目录右富排版离线手册阅读器，以及 GitHub / Gitee 双源更新检查（`SHA-256` 校验）。

## 系统支持

- **macOS**：macOS 12 Monterey 及以上（Apple Silicon `mac-arm64` / Intel `mac-x64`）
- **Windows**：Windows 10 / Windows 11（64 位 `win-x64`）
- **Linux**：64 位桌面发行版（`.deb` / `.rpm`）

> [!NOTE]
> **macOS 首次打开未公证开发包提示**：开源阶段安装包暂未购买 Apple Developer ID 公证证书，若双击提示“无法打开”或“已损坏”，将其拖入「应用程序」后在终端执行一次放行命令即可：
> ```bash
> xattr -cr "/Applications/GitID Desktop.app"
> ```

## 本地开发与构建

环境要求：**JDK 21 (LTS)** 与本地 `git` / `ssh` 工具链（无需预装全局 Maven，使用内置 Maven Wrapper）。

```bash
# 1. 运行全量核心单元与集成测试
./mvnw clean test

# 2. 编译全部模块（gitid-core + gitid-ui）
./mvnw -DskipTests compile

# 3. 直接启动桌面端（或直接执行 bash run-dev.sh）
./mvnw -pl gitid-ui -am javafx:run
```

## 打包与远程发布

详见 [跨平台构建与远程更新清单说明](packaging/README-zh.md)（[English](packaging/README-en.md)）。支持通过 GitHub Actions（[.github/workflows/release.yml](.github/workflows/release.yml)）在推送 `v*` 标签时自动构建 macOS (`arm64` / `x64`)、Windows (`x64`)、Linux (`x64`) 四端安装包并生成 `update-manifest.json`。

## 开源协议与官方主页

- 官方主页：[https://suncall.net](https://suncall.net)（日出来电 · suncall）
- 开源协议：[Apache License 2.0](LICENSE)
- 内置开源字体：`Noto Sans SC` 与 `JetBrains Mono`（遵循 `SIL Open Font License 1.1`，详见 [OFL-LICENSE.txt](gitid-ui/src/main/resources/fonts/OFL-LICENSE.txt)）
