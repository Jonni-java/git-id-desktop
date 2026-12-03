# GitID Desktop 更新日志（Changelog）

本文件随应用安装包内置，每次升级至新版本后首次启动时将自动向您展示该版本的重点更新说明。

## v1.0.0 (2026-12-03)

### 核心特性
- **多账号库与 SSH 物理隔离**：支持 GitHub、Gitee、GitCode、GitLab、自建 Gitea；一键生成并复制专用 `ed25519` 公钥，自动托管 `~/.ssh/config`（强制 `IdentityAgent none` + `IdentitiesOnly yes`）与 `known_hosts` 主机指纹，个人令牌（PAT）加密存入系统原生密码保险箱。
- **项目目录绑定 & pre-push 防错推保护锁**：按仓库局部 `git config --local` 绑定身份与专属 SSH 通道，不污染全局配置；修改账号名称或提交邮箱时自动同步更新所有已绑定项目及其保护锁。
- **1 主 N 从多平台一键分发 & 开源收件箱**：支持单个仓库同时分发至 GitHub / Gitee / GitCode / GitLab 等多平台，输入仓库地址自动匹配对应平台账号；支持本地缺失 remote 自动自愈、无损切换主平台、镜像安全预演及收件箱 PR / Issue 拉回合并。
- **双语离线操作手册 & 5 套主题外观**：支持「日出来电 / 月出来电 / 极夜蓝 / 暮云灰 / 晴空白」及跟随系统昼夜切换，内嵌 `Noto Sans SC` / `JetBrains Mono` 开源字体，提供左目录右富排版双语离线手册。
- **更新机制与版本日志**：默认对接 Gitee 更新源，支持启动自动检查、跳过指定版本、强制安全更新、SHA-256 下载校验，以及版本升级后首次启动自动弹出更新日志弹窗。

### 重要修复与兼容增强
- 兼容 Gitee 带 ANSI 彩色转义码的 SSH 认证提示与 GitCode 无感叹号欢迎语格式。
- 修复二次弹窗动画竞争问题，新增 `SHA-256` 仓库不被 Gitee / GitCode 接收的事前检测预警与中文错误翻译。
- 修复镜像推送仅同步本地 `refs/heads/*` 与 `refs/tags/*`，避免推送无关的 `refs/remotes/*` 引用。
