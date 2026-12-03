package com.suncall.gitid.ui.view;

import com.suncall.gitid.ui.component.AppFonts;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import com.suncall.gitid.ui.component.SegmentedSlider;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.CacheHint;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Full-page user handbook view featuring Simple/Detailed step toggle,
 * 5-platform PAT guide, plain-language troubleshooting, and a native
 * 2-column rich Markdown offline manual reader (-zh / -en).
 */
public final class GuideAndOnboardingView extends VBox {

    private static final Pattern INLINE_TOKEN_PATTERN =
            Pattern.compile("\\*\\*([^*]+)\\*\\*|`([^`]+)`|\\[([^\\]]+)]\\(([^)]+)\\)");
    private static final Pattern TABLE_SEP_PATTERN =
            Pattern.compile("^\\|?(?:\\s*:?-{2,}:?\\s*\\|)+\\s*:?-{2,}:?\\s*\\|?$");

    private final BooleanSupplier reduceMotion;
    private final Consumer<String> toastNotifier;

    private final SegmentedSlider topTabs;
    private final StackPane tabContentHost = new StackPane();
    private final List<String> tabOrder = List.of("steps", "platforms", "errors", "manual");
    private String currentTab = "steps";

    private SegmentedSlider stepModeSlider;
    private VBox simpleStepsBox;
    private VBox detailedStepsBox;

    // 2-column rich offline manual state
    private TextField docSearchField;
    private Button clearSearchBtn;
    private Label docStatusLabel;
    private Label tocHeaderLabel;
    private VBox tocButtonsBox;
    private VBox docContentBox;
    private ScrollPane docViewportScroll;
    private String currentDocLang = "zh";
    private final List<DocSection> docSections = new ArrayList<>();
    private Label emptySearchLabel;
    private Button activeTocBtn;

    public GuideAndOnboardingView(BooleanSupplier reduceMotion, Consumer<String> toastNotifier) {
        super(14);
        this.reduceMotion = reduceMotion;
        this.toastNotifier = toastNotifier != null ? toastNotifier : msg -> {
        };

        VBox stepsTab = buildStepsTab();
        ScrollPane platformsTab = wrapScroll(buildPlatformsTab());
        ScrollPane errorsTab = wrapScroll(buildErrorsTab());
        VBox manualTab = buildManualTab();

        tabContentHost.getChildren().setAll(stepsTab, platformsTab, errorsTab, manualTab);
        platformsTab.setVisible(false);
        platformsTab.setManaged(false);
        errorsTab.setVisible(false);
        errorsTab.setManaged(false);
        manualTab.setVisible(false);
        manualTab.setManaged(false);
        VBox.setVgrow(tabContentHost, Priority.ALWAYS);

        this.topTabs = new SegmentedSlider(
                List.of(
                        new SegmentedSlider.Option("steps", "使用步骤"),
                        new SegmentedSlider.Option("platforms", "5 平台钥匙 & PAT"),
                        new SegmentedSlider.Option("errors", "常见报错解释"),
                        new SegmentedSlider.Option("manual", "完整离线手册")),
                "steps",
                SegmentedSlider.Style.SOFT,
                reduceMotion,
                key -> {
                    int dir = tabOrder.indexOf(key) >= tabOrder.indexOf(currentTab) ? 1 : -1;
                    currentTab = key;
                    Node target = switch (key) {
                        case "platforms" -> platformsTab;
                        case "errors" -> errorsTab;
                        case "manual" -> manualTab;
                        default -> stepsTab;
                    };
                    for (Node child : tabContentHost.getChildren()) {
                        boolean show = child == target;
                        child.setVisible(show);
                        child.setManaged(show);
                    }
                    MotionEffects.playHorizontalSwitch(target, dir, reduceMotion);
                });

        getChildren().addAll(buildHeader(), topTabs, tabContentHost);
    }

    /**
     * Legacy helper so modal callers also render the upgraded handbook cleanly.
     */
    public static void openGuideModal(OverlayHost overlay, BooleanSupplier reduceMotion) {
        GuideAndOnboardingView page = new GuideAndOnboardingView(reduceMotion, msg -> {
        });
        page.setPrefHeight(540);
        Button ok = new Button("我知道了");
        ok.getStyleClass().add("btn-accent");
        ok.setOnAction(e -> overlay.closeModal());
        MotionEffects.attachButtonPress(ok, reduceMotion);
        HBox footer = new HBox(ok);
        footer.setAlignment(Pos.CENTER_RIGHT);
        overlay.openModal("📖 GitID 使用手册与离线文档", page, footer, 860);
    }

    public void selectTab(String tabKey) {
        topTabs.select(tabKey, true);
    }

    public void setLayoutFrozen(boolean frozen) {
        if (docViewportScroll == null || docContentBox == null) {
            return;
        }
        if (frozen) {
            double w = docContentBox.getWidth();
            if (docViewportScroll.isFitToWidth() && w > 0) {
                docViewportScroll.setFitToWidth(false);
                docContentBox.setMinWidth(w);
                docContentBox.setPrefWidth(w);
                docContentBox.setMaxWidth(w);
            }
        } else {
            docContentBox.setMinWidth(Region.USE_COMPUTED_SIZE);
            docContentBox.setPrefWidth(Region.USE_COMPUTED_SIZE);
            docContentBox.setMaxWidth(Double.MAX_VALUE);
            docViewportScroll.setFitToWidth(true);
        }
    }

    public void selectStepMode(String mode) {
        selectTab("steps");
        if (stepModeSlider != null) {
            stepModeSlider.select(mode, true);
        }
    }

    private HBox buildHeader() {
        Label title = new Label("使用手册与离线文档");
        title.getStyleClass().add("page-title");
        Label sub = new Label("不用背任何 Git 命令，全部内容内置打包，断网也能随时查阅；支持简易/详细步骤切换与中英双语");
        sub.getStyleClass().add("muted-text");
        sub.setWrapText(true);
        VBox left = new VBox(3, title, sub);
        HBox.setHgrow(left, Priority.ALWAYS);

        Label tag = new Label("USER_GUIDE-zh.md / USER_GUIDE-en.md");
        tag.getStyleClass().addAll("badge-muted", "mono-text");

        HBox header = new HBox(12, left, tag);
        header.setAlignment(Pos.CENTER_LEFT);
        return header;
    }

    private VBox buildStepsTab() {
        Label hint = new Label("新用户先看「简易步骤」建立印象，配置 PAT 令牌与软件内收发 PR 请切换到「详细使用步骤」");
        hint.getStyleClass().add("muted-text");
        hint.setWrapText(true);
        HBox.setHgrow(hint, Priority.ALWAYS);

        this.simpleStepsBox = buildSimpleStepsBox();
        this.detailedStepsBox = buildDetailedStepsBox();
        StackPane stepHost = new StackPane(simpleStepsBox);

        this.stepModeSlider = new SegmentedSlider(
                List.of(
                        new SegmentedSlider.Option("simple", "简易步骤（3 步速览）"),
                        new SegmentedSlider.Option("detailed", "详细使用步骤（保姆级）")),
                "simple",
                SegmentedSlider.Style.ACCENT,
                reduceMotion,
                mode -> {
                    boolean toDetailed = "detailed".equals(mode);
                    Node target = toDetailed ? detailedStepsBox : simpleStepsBox;
                    stepHost.getChildren().setAll(target);
                    MotionEffects.playHorizontalSwitch(target, toDetailed ? 1 : -1, reduceMotion);
                });

        HBox bar = new HBox(12, hint, stepModeSlider);
        bar.getStyleClass().add("g-card");
        bar.setPadding(new Insets(12, 16, 12, 16));
        bar.setAlignment(Pos.CENTER_LEFT);

        ScrollPane scroll = wrapScroll(stepHost);
        VBox wrap = new VBox(12, bar, scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return wrap;
    }

    private VBox buildSimpleStepsBox() {
        Button toDetailedBtn = new Button("切换到「详细使用步骤（含 PAT 获取与收发 PR）」→");
        toDetailedBtn.getStyleClass().add("btn-soft");
        toDetailedBtn.setOnAction(e -> selectStepMode("detailed"));
        MotionEffects.attachButtonPress(toDetailedBtn, reduceMotion);

        HBox cta = new HBox(10,
                mutedLabel("想看每个平台如何生成 PAT 个人访问令牌、如何在软件里直接收发与合并 PR？"),
                new Region(),
                toDetailedBtn);
        HBox.setHgrow(cta.getChildren().get(1), Priority.ALWAYS);
        cta.getStyleClass().add("g-card");
        cta.setPadding(new Insets(14, 16, 14, 16));
        cta.setAlignment(Pos.CENTER_LEFT);

        return new VBox(12,
                stepCard("第 1 步：建好账号", "badge-soft",
                        "点击左侧「账号与钥匙 → + 添加账号」，填好平台、账号备注名、用户名（@handle）与提交邮箱（区分公司与个人邮箱）。", false),
                stepCard("第 2 步：贴公钥 + 填 PAT 令牌并测通绿灯", "badge-soft",
                        "软件自动生成专用 ed25519 密钥。点「复制公钥」贴到平台网页，再到「令牌与测试」填入个人访问令牌（PAT）点「立即执行 SSH + 令牌双重测试」亮绿灯。", false),
                stepCard("第 3 步：绑项目、多平台分发与收发 PR", "badge-soft",
                        "在「项目与保护锁」绑定目录或顶部点「+ 用身份拉取」；平时继续用 IDEA / VS Code 正常开发提交，多平台同步与 PR 处理在「多平台与 PR」一站搞定。", false),
                cta);
    }

    private VBox buildDetailedStepsBox() {
        Button jumpPatBtn = new Button("查看「5 平台钥匙 & PAT」速查卡 →");
        jumpPatBtn.getStyleClass().add("btn-soft");
        jumpPatBtn.setOnAction(e -> selectTab("platforms"));
        MotionEffects.attachButtonPress(jumpPatBtn, reduceMotion);

        Button jumpDocBtn = new Button("打开「完整离线手册」全文检索 →");
        jumpDocBtn.getStyleClass().add("btn-sub");
        jumpDocBtn.setOnAction(e -> selectTab("manual"));
        MotionEffects.attachButtonPress(jumpDocBtn, reduceMotion);

        VBox patCard = stepCard(
                "步骤 3（重点）：获取 5 大平台个人访问令牌（PAT）用于身份核验与收发 PR",
                "badge-accent",
                "• GitHub：头像 → Settings → Developer settings → Personal access tokens → Tokens (classic) 勾选 repo + read:user（或 Fine-grained 给 Pull requests & Issues Read and write + Metadata Read-only）。\n"
                        + "• Gitee（码云）：头像 → 设置 → 安全设置 → 私人令牌 → 生成新令牌，勾选 user_info、projects、pull_requests、issues。\n"
                        + "• GitCode：头像 → 个人设置 → 访问令牌 → 新建访问令牌，勾选用户信息与仓库 / PR / Issue 读写权限（接口偶发波动会自动降级为网页快捷入口）。\n"
                        + "• GitLab（含自建）：头像 → Preferences → Access Tokens → Add new token，勾选 api（仅核验不回复可只勾 read_user + read_api；自建实例自动推导 /api/v4）。\n"
                        + "• Gitea（自建）：头像 → 设置 → 应用（Applications）→ 管理访问令牌，勾选 read:user、write:repository、write:issue。\n"
                        + "填回位置：打开账号卡片 →「令牌与测试」粘贴 PAT → 点击「立即执行 SSH + 令牌双重测试」亮绿灯即就绪（令牌加密存在系统保险箱，不落明文）。",
                true);
        HBox patActions = new HBox(8, jumpPatBtn, jumpDocBtn);
        patCard.getChildren().add(patActions);

        VBox prCard = stepCard(
                "步骤 5（重点）：多平台一键分发 & 在软件内直接收发 / 合并 PR 全闭环",
                "badge-accent",
                "1. 1 主 N 从一键分发：进入「多平台与 PR → 1 主 N 从一键分发」→ 选项目 →「+ 添加分发平台」（设 1 个主维护平台 + 多个独立维护 / 镜像备份从平台）→「一键推送到全部 N 个平台」。\n"
                        + "2. 收取 PR / Issue：顶部滑块切到「PR / Issue 收件箱」→ 选全部或单项目 →「立即刷新收件箱」（未配 PAT 或接口波动会自动展示「网页查看 / 回复」）。\n"
                        + "3. 隔离身份直接回复：点「查看对话」阅读历史评论；在卡片输入框填好回复后点「发送回复」，自动以对应平台隔离身份留言。\n"
                        + "4. 防分叉合并外部 PR（标准 4 步，切忌在镜像网页直接点合并）：\n"
                        + "   ① 保证本地工作区无未提交修改并位于主分支；\n"
                        + "   ② 点「拉到本地合并（保留作者署名）」（拉取到 gitid/pr-<平台>-<编号> 并 --no-ff 合并，遇冲突自动安全回滚并保留审查分支）；\n"
                        + "   ③ 切回分发页点「一键推送到全部 N 个平台」同步全网；\n"
                        + "   ④ 回到收件箱点「答谢并关闭」。\n"
                        + "5. 发起新 PR：本地 IDE 切新分支并 Push（受 GitID 保护锁护航）后，前往对应平台网页点击新建 PR 即可。",
                true);

        return new VBox(12,
                stepCard("步骤 1：安装与 macOS 首次启动放行", "badge-soft",
                        "双击 .dmg 将 GitID Desktop.app 拖入「应用程序」。开发版暂未购买苹果公证签名，首次双击若提示无法打开/已损坏，终端执行一次：xattr -cr \"/Applications/GitID Desktop.app\"。", false),
                stepCard("步骤 2：添加隔离账号、生成 SSH 钥匙与写入主机指纹", "badge-soft",
                        "进入「账号与钥匙 → + 添加账号」选平台、填备注名、@handle 与专属提交邮箱，点击「保存并配置隔离通道」自动生成 ed25519 密钥并写入 ~/.ssh/config 隔离块；点开账号「安全钥匙」复制公钥贴入平台网页并点「写入主机指纹」。", false),
                patCard,
                stepCard("步骤 4：绑定本地项目或带身份 Clone，日常照常在 IDE 开发", "badge-soft",
                        "已有项目在「项目与保护锁 → + 添加已有项目」选中含 .git 的项目根目录，勾选专属 SSH 通道与兼容 Husky 的 pre-push 保护锁；新项目可直接在顶部点「+ 用身份拉取」。之后平时继续用 IDEA / VS Code 正常提交推送。", false),
                prCard,
                stepCard("步骤 6：后悔药快照回滚、5 套主题、远程更新与双模式卸载", "badge-soft",
                        "所有 SSH 与保护锁改写均自动留存备份快照，可在「撤销与快照」一键原子回滚；在「系统设置」可切换 5 套主题（支持跟随系统）、检查更新及执行「保留本地数据 / 彻底清除全部数据」双模式卸载。", false));
    }

    private VBox buildPlatformsTab() {
        return new VBox(12,
                platformCard("GitHub", "Classic: repo + read:user",
                        "SSH 公钥：右上角头像 → Settings → SSH and GPG keys → New SSH key\n"
                                + "PAT（Classic，最省心）：Settings → Developer settings → Personal access tokens → Tokens (classic) → Generate new token → 勾选 repo + read:user（纯公开仓库可用 public_repo + read:user）\n"
                                + "PAT（Fine-grained）：Repository permissions 开启 Pull requests (Read & write)、Issues (Read & write)、Metadata (Read-only)"),
                platformCard("Gitee（码云）", "user_info / projects / pull_requests / issues",
                        "SSH 公钥：右上角头像 → 设置 → 安全设置 → SSH 公钥\n"
                                + "PAT 私人令牌：设置 → 安全设置 → 私人令牌 → + 生成新令牌 → 勾选 user_info、projects、pull_requests、issues → 输入密码确认后立即复制"),
                platformCard("GitCode", "用户信息 + 仓库 / PR / Issue 读写",
                        "SSH 公钥：右上角头像 → 个人设置 → SSH 公钥\n"
                                + "PAT 访问令牌：个人设置 → 访问令牌 → 新建访问令牌 → 勾选用户信息查看与仓库 / PR / Issue 读写权限\n"
                                + "说明：若开放接口出现临时波动，收件箱会自动降级为网页快捷按钮，完全不影响 SSH 推拉代码"),
                platformCard("GitLab（含企业自建实例）", "api（只读可 read_user + read_api）",
                        "SSH 公钥：左上角头像 → Preferences → SSH Keys → Add new key\n"
                                + "PAT 访问令牌：Preferences → Access Tokens → Add new token → 需在软件内回复/关闭 MR 时勾选 api，仅核验身份可只勾 read_user + read_api\n"
                                + "说明：企业自建域名会自动推导 https://<域名>/api/v4"),
                platformCard("Gitea（自建私有服务）", "read:user / write:repository / write:issue",
                        "SSH 公钥：右上角头像 → 设置（Settings）→ SSH / GPG 密钥 → 增加密钥\n"
                                + "PAT 访问令牌：设置 → 应用（Applications）→ 管理访问令牌（Manage Access Tokens）→ 勾选 read:user、write:repository、write:issue → 生成令牌"));
    }

    private VBox buildErrorsTab() {
        return new VBox(12,
                errorCard("Permission denied (publickey)（平台还没认出你的 SSH 钥匙）", "badge-danger",
                        "解释：平台网页里还没贴这把钥匙，或者把 A 账号的公钥贴到了 B 账号里。\n解决：去「账号与钥匙 → 安全钥匙」点「复制公钥」，确认贴入对应的网页账号后再运行双重测试。"),
                errorCard("401 / 403 PAT Error（令牌校验失败或无 PR / Issue 写权限）", "badge-warn",
                        "解释：令牌已过期、粘贴带了前后空格，或申请令牌时漏勾了 PR / Issue 写入权限。\n解决：按「5 平台钥匙 & PAT」说明重新生成令牌，在「令牌与测试」覆盖保存并重测。"),
                errorCard("403 / remote: Permission to X denied to Y（HTTPS 缓存密码串号）", "badge-warn",
                        "解释：以前用 HTTPS 缓存了另一个账号的密码，系统密码框串号了。\n解决：在「项目与保护锁」将该仓库切换到推荐的专属 SSH 隔离通道即可彻底根治。"),
                errorCard("refusing to merge unrelated histories（本地与远端提交历史无关，已拒绝合并）", "badge-warn",
                        "解释：本地仓库和远端仓库没有共同的起始提交（常见于两边各自独立初始化，或不小心关联到了另一个仓库），Git 为防止误合并已自动拦截。\n解决：先去网页确认没有关联错仓库；若确认是同一项目且需保留两边文件，再执行 git pull origin <分支名> --allow-unrelated-histories 合并后推送。"),
                errorCard("[rejected] non-fast-forward / fetch first（远端已有新提交，推送已暂停）", "badge-warn",
                        "解释：远端有人改过代码（例如在镜像网页直接点了合并），直接推送会覆盖历史。\n解决：不要强推！在 IDE 先 Pull 合并，或统一改用收件箱「拉到本地合并（保留作者署名）」流程。"),
                errorCard("(forced update)（远端分支历史已被强推改写）", "badge-warn",
                        "解释：远端分支的历史记录被强制覆盖重写过，不再顺着你本地之前的提交线性延续。\n解决：先检查远端网页提交记录，确认未绑错仓库且无须保留的线上改动后再决定合并或同步方式。"),
                errorCard("pre-push Guard Blocked（防错推保护锁拦截推送）", "badge-danger",
                        "解释：保护锁已生效！当前项目局部邮箱或远端通道地址与绑定身份不一致。\n解决：打开「项目与保护锁」查看差异说明并点击「一键改写通道地址」或更新绑定。"),
                errorCard("does not support this repository's hash algorithm（SHA-256 仓库不被 Gitee / GitCode 支持）", "badge-warn",
                        "解释：本地 Git 仓库初始化为 SHA-256 对象格式，但 Gitee、GitCode 等平台目前仅支持标准 SHA-1 仓库，推送时会被服务端直接拒绝。\n解决：终端运行 git rev-parse --show-object-format 确认格式；通过 git init --object-format=sha1 配合 git fast-export / fast-import 转为 SHA-1，并运行 git config --global init.defaultObjectFormat sha1 固定默认格式。"),
                errorCard("This operation is not allowed because the repository is an image repository（GitCode 镜像仓只读禁推）", "badge-warn",
                        "解释：目标仓库在平台网页端被创建为「镜像/外部导入同步仓库」，服务端默认锁死写权限，不允许从本地直接 git push。\n解决：在平台网页打开该仓库的「设置 → 仓库镜像」关闭同步规则，或删除后重新新建普通空白仓库（不要勾选导入/镜像与初始化 README）。"),
                errorCard("403 Resource not accessible by personal access token（GitHub PAT 缺少 Actions / Release 写权限）", "badge-warn",
                        "解释：保存的 GitHub 个人令牌缺少触发 Actions 云端打包或创建 Release 的权限。\n解决：前往 GitHub Settings → Developer settings → Personal access tokens 编辑当前令牌：细粒度令牌开启 Actions: Read and write 与 Contents: Read and write；经典令牌勾选 repo 与 workflow，保存后原令牌立即生效。"));
    }

    private VBox buildManualTab() {
        this.docSearchField = new TextField();
        docSearchField.setPromptText("搜索完整离线手册关键词（例如：PAT、GitHub、PR、合并、xattr、回滚）");
        docSearchField.setStyle("-fx-background-color: -app-bg; -fx-border-color: -app-border; "
                + "-fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 7 12 7 12; -fx-text-fill: -app-text;");
        HBox.setHgrow(docSearchField, Priority.ALWAYS);

        this.docStatusLabel = new Label("全章展示中");
        docStatusLabel.getStyleClass().add("muted-text");

        this.clearSearchBtn = new Button("清空");
        clearSearchBtn.getStyleClass().add("btn-sub");
        clearSearchBtn.setVisible(false);
        clearSearchBtn.setManaged(false);
        clearSearchBtn.setOnAction(e -> docSearchField.clear());
        MotionEffects.attachButtonPress(clearSearchBtn, reduceMotion);

        SegmentedSlider langSlider = new SegmentedSlider(
                List.of(
                        new SegmentedSlider.Option("zh", "中文 (-zh)"),
                        new SegmentedSlider.Option("en", "English (-en)")),
                "zh",
                SegmentedSlider.Style.SOFT,
                reduceMotion,
                lang -> {
                    this.currentDocLang = lang;
                    reloadManualDocument();
                });

        HBox toolbar = new HBox(10, docSearchField, docStatusLabel, clearSearchBtn, langSlider);
        toolbar.getStyleClass().add("g-card");
        toolbar.setPadding(new Insets(10, 14, 10, 14));
        toolbar.setAlignment(Pos.CENTER_LEFT);

        this.tocHeaderLabel = new Label("章节目录");
        tocHeaderLabel.getStyleClass().add("nav-group-label");
        this.tocButtonsBox = new VBox(4);
        VBox tocCard = new VBox(8, tocHeaderLabel, tocButtonsBox);
        tocCard.setPadding(new Insets(12));

        ScrollPane tocScroll = wrapScroll(tocCard);
        tocScroll.getStyleClass().add("g-card-flat");
        tocScroll.setPrefWidth(232);
        tocScroll.setMinWidth(210);
        tocScroll.setMaxWidth(240);

        this.docContentBox = new VBox(16);
        docContentBox.setPadding(new Insets(20, 24, 24, 24));
        this.docViewportScroll = wrapScroll(docContentBox);
        docViewportScroll.getStyleClass().add("g-card-flat");
        docViewportScroll.vvalueProperty().addListener((obs, o, nv) -> syncTocHighlightOnScroll());
        HBox.setHgrow(docViewportScroll, Priority.ALWAYS);

        HBox split = new HBox(14, tocScroll, docViewportScroll);
        VBox.setVgrow(split, Priority.ALWAYS);

        docSearchField.textProperty().addListener((obs, o, q) -> applyDocSearch());
        reloadManualDocument();

        VBox wrap = new VBox(12, toolbar, split);
        VBox.setVgrow(wrap, Priority.ALWAYS);
        return wrap;
    }

    private void reloadManualDocument() {
        boolean isEn = "en".equals(currentDocLang);
        docSearchField.setPromptText(isEn
                ? "Search offline manual (e.g. PAT, GitHub, PR, merge, xattr, rollback)"
                : "搜索完整离线手册关键词（例如：PAT、GitHub、PR、合并、xattr、回滚）");
        clearSearchBtn.setText(isEn ? "Clear" : "清空");
        tocHeaderLabel.setText(isEn ? "Table of Contents" : "章节目录");

        String resourcePath = isEn ? "/docs/USER_GUIDE-en.md" : "/docs/USER_GUIDE-zh.md";
        String markdown = loadEmbeddedGuide(resourcePath);
        renderMarkdownIntoReader(markdown, resourcePath, isEn);
        applyDocSearch();
        Platform.runLater(() -> docViewportScroll.setVvalue(0.0));
    }

    private void renderMarkdownIntoReader(String markdown, String resourcePath, boolean isEn) {
        tocButtonsBox.getChildren().clear();
        docContentBox.getChildren().clear();
        docSections.clear();
        activeTocBtn = null;

        VBox introBox = new VBox(10);
        VBox currentTarget = introBox;
        String currentSecTitle = isEn ? "Overview" : "概览";
        StringBuilder currentSearchText = new StringBuilder();
        DocSection activeSection = null;

        String[] lines = markdown.replace("\r\n", "\n").split("\n", -1);
        boolean firstLine = true;
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.trim();

            if (firstLine) {
                firstLine = false;
                if (trimmed.startsWith("[") && trimmed.contains("USER_GUIDE-")) {
                    i++;
                    continue;
                }
            }

            if (trimmed.isEmpty()) {
                i++;
                continue;
            }

            // Fenced code block
            if (trimmed.startsWith("```")) {
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].trim().startsWith("```")) {
                    if (!code.isEmpty()) {
                        code.append('\n');
                    }
                    code.append(lines[i]);
                    i++;
                }
                if (i < lines.length) {
                    i++;
                }
                String codeStr = code.toString();
                currentTarget.getChildren().add(buildCodeBlock(codeStr, isEn));
                currentSearchText.append(' ').append(codeStr);
                continue;
            }

            // Horizontal divider
            if ("---".equals(trimmed) || "***".equals(trimmed)) {
                Region hr = new Region();
                hr.getStyleClass().add("nav-group-line");
                currentTarget.getChildren().add(hr);
                i++;
                continue;
            }

            // Main title (# )
            if (trimmed.startsWith("# ") && !trimmed.startsWith("## ")) {
                String h1Text = trimmed.substring(2).trim();
                Label h1 = new Label(h1Text);
                h1.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: -app-text;");
                h1.setWrapText(true);

                Label badge = new Label(isEn
                        ? "Offline Ready · " + resourcePath
                        : "离线可读 · " + resourcePath);
                badge.getStyleClass().add("badge-soft");
                if (isEn) {
                    badge.getStyleClass().add("mono-text");
                }
                introBox.getChildren().addAll(badge, h1);
                currentSearchText.append(' ').append(h1Text);
                i++;
                continue;
            }

            // Chapter heading (## ) -> creates navigable DocSection
            if (trimmed.startsWith("## ")) {
                if (activeSection != null) {
                    activeSection.setSearchableText(currentSearchText.toString().toLowerCase(Locale.ROOT));
                }
                currentSecTitle = trimmed.substring(3).trim();
                currentSearchText = new StringBuilder(currentSecTitle);

                VBox secBox = new VBox(10);
                secBox.setPadding(new Insets(6, 0, 6, 0));
                secBox.setCache(true);
                secBox.setCacheHint(CacheHint.QUALITY);

                Label h2 = new Label(currentSecTitle);
                h2.setStyle("-fx-font-size: 15.5px; -fx-font-weight: bold; -fx-text-fill: -app-text;");
                h2.setWrapText(true);
                Region underline = new Region();
                underline.getStyleClass().add("nav-group-line");
                secBox.getChildren().addAll(h2, underline);

                Button tocBtn = createTocButton(currentSecTitle);
                DocSection section = new DocSection(currentSecTitle, secBox, tocBtn);
                tocBtn.setOnAction(e -> scrollToSection(section));
                tocButtonsBox.getChildren().add(tocBtn);
                docSections.add(section);
                docContentBox.getChildren().add(secBox);

                activeSection = section;
                currentTarget = secBox;
                i++;
                continue;
            }

            // Subheadings (### / ####)
            if (trimmed.startsWith("### ") || trimmed.startsWith("#### ")) {
                int cut = trimmed.startsWith("#### ") ? 5 : 4;
                String subText = trimmed.substring(cut).trim();
                Label h3 = new Label(subText);
                h3.setStyle(cut == 4
                        ? "-fx-font-size: 13.5px; -fx-font-weight: bold; -fx-text-fill: -app-text;"
                        : "-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: -app-accent;");
                h3.setWrapText(true);
                h3.setPadding(new Insets(4, 0, 0, 0));
                currentTarget.getChildren().add(h3);
                currentSearchText.append(' ').append(subText);
                i++;
                continue;
            }

            // Blockquote callout (>)
            if (trimmed.startsWith(">")) {
                List<String> quoteLines = new ArrayList<>();
                while (i < lines.length && lines[i].trim().startsWith(">")) {
                    String qt = lines[i].trim().substring(1).trim();
                    if (!qt.isEmpty()) {
                        quoteLines.add(qt);
                    }
                    i++;
                }
                String joined = String.join("\n", quoteLines);
                currentTarget.getChildren().add(buildCalloutBox(quoteLines));
                currentSearchText.append(' ').append(joined);
                continue;
            }

            // Markdown table (| col | col |)
            if (trimmed.startsWith("|")) {
                List<String> tableLines = new ArrayList<>();
                while (i < lines.length && lines[i].trim().startsWith("|")) {
                    tableLines.add(lines[i].trim());
                    i++;
                }
                Node tableNode = buildMarkdownTable(tableLines);
                if (tableNode != null) {
                    currentTarget.getChildren().add(tableNode);
                    currentSearchText.append(' ').append(String.join(" ", tableLines));
                }
                continue;
            }

            // Bullet or numbered list item
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.matches("^\\d+\\.\\s+.*")) {
                Node listRow = buildListItem(line);
                currentTarget.getChildren().add(listRow);
                currentSearchText.append(' ').append(trimmed);
                i++;
                continue;
            }

            // Normal paragraph
            TextFlow pFlow = buildRichTextFlow(trimmed, "-app-text-muted", 12.8);
            currentTarget.getChildren().add(pFlow);
            currentSearchText.append(' ').append(trimmed);
            i++;
        }

        if (activeSection != null) {
            activeSection.setSearchableText(currentSearchText.toString().toLowerCase(Locale.ROOT));
        }
        if (!introBox.getChildren().isEmpty()) {
            introBox.setCache(true);
            introBox.setCacheHint(CacheHint.QUALITY);
            docContentBox.getChildren().add(0, introBox);
        }

        this.emptySearchLabel = new Label(isEn ? "No matching sections found." : "未找到匹配章节。");
        emptySearchLabel.getStyleClass().add("muted-text");
        emptySearchLabel.setPadding(new Insets(16));
        emptySearchLabel.setVisible(false);
        emptySearchLabel.setManaged(false);
        docContentBox.getChildren().add(emptySearchLabel);

        if (!docSections.isEmpty()) {
            highlightTocButton(docSections.get(0).tocBtn());
        }
    }

    private Button createTocButton(String title) {
        Button btn = new Button(title);
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.setAlignment(Pos.CENTER_LEFT);
        btn.setWrapText(true);
        btn.getStyleClass().add("btn-card");
        btn.setStyle("-fx-background-color: transparent; -fx-border-color: transparent; -fx-padding: 6 10 6 10; "
                + "-fx-font-size: 12px; -fx-text-fill: -app-text-muted; -fx-min-height: 28;");
        MotionEffects.attachButtonPress(btn, reduceMotion);
        return btn;
    }

    private void highlightTocButton(Button active) {
        if (activeTocBtn == active) {
            return;
        }
        if (activeTocBtn != null) {
            activeTocBtn.setStyle("-fx-background-color: transparent; -fx-border-color: transparent; -fx-padding: 6 10 6 10; "
                    + "-fx-font-size: 12px; -fx-text-fill: -app-text-muted; -fx-min-height: 28;");
        }
        if (active != null) {
            active.setStyle("-fx-background-color: -app-accent-soft; -fx-border-color: -app-accent-border; "
                    + "-fx-border-width: 1; -fx-border-radius: 10; -fx-background-radius: 10; "
                    + "-fx-padding: 6 10 6 10; -fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: -app-accent;");
        }
        activeTocBtn = active;
    }

    private void syncTocHighlightOnScroll() {
        if (docSections.isEmpty() || docViewportScroll == null) {
            return;
        }
        double scrollable = docContentBox.getHeight() - docViewportScroll.getViewportBounds().getHeight();
        if (scrollable <= 0) {
            return;
        }
        double topY = docViewportScroll.getVvalue() * scrollable + 48;
        DocSection matched = null;
        for (DocSection sec : docSections) {
            if (!sec.container().isVisible()) {
                continue;
            }
            if (matched == null || sec.container().getBoundsInParent().getMinY() <= topY) {
                matched = sec;
            } else {
                break;
            }
        }
        if (matched != null) {
            highlightTocButton(matched.tocBtn());
        }
    }

    private void scrollToSection(DocSection section) {
        highlightTocButton(section.tocBtn());
        Platform.runLater(() -> {
            double contentHeight = docContentBox.getHeight();
            double viewportHeight = docViewportScroll.getViewportBounds().getHeight();
            double scrollable = contentHeight - viewportHeight;
            if (scrollable <= 0) {
                docViewportScroll.setVvalue(0.0);
                return;
            }
            double y = section.container().getBoundsInParent().getMinY();
            double v = Math.max(0.0, Math.min(1.0, y / scrollable));
            docViewportScroll.setVvalue(v);
        });
    }

    private void applyDocSearch() {
        boolean isEn = "en".equals(currentDocLang);
        String raw = docSearchField.getText();
        String q = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        boolean hasQuery = !q.isEmpty();

        clearSearchBtn.setVisible(hasQuery);
        clearSearchBtn.setManaged(hasQuery);

        int hits = 0;
        for (DocSection sec : docSections) {
            boolean matched = !hasQuery || sec.searchableText().contains(q);
            sec.container().setVisible(matched);
            sec.container().setManaged(matched);
            sec.tocBtn().setVisible(matched);
            sec.tocBtn().setManaged(matched);
            if (matched) {
                hits++;
            }
        }

        boolean noHits = hasQuery && hits == 0;
        if (emptySearchLabel != null) {
            emptySearchLabel.setVisible(noHits);
            emptySearchLabel.setManaged(noHits);
        }

        if (!hasQuery) {
            docStatusLabel.setText(isEn ? "All sections" : "全章展示中");
        } else {
            docStatusLabel.setText(isEn
                    ? "Matched " + hits + " / " + docSections.size() + " sections"
                    : "命中 " + hits + " / " + docSections.size() + " 章");
        }
    }

    private VBox buildCodeBlock(String codeStr, boolean isEn) {
        Label codeLbl = new Label(codeStr);
        if (AppFonts.isAsciiOnly(codeStr)) {
            codeLbl.getStyleClass().add("mono-text");
        }
        codeLbl.setWrapText(true);
        codeLbl.setStyle("-fx-text-fill: -app-text; -fx-font-size: 12px;");
        HBox.setHgrow(codeLbl, Priority.ALWAYS);

        Button copyBtn = new Button(isEn ? "Copy" : "复制命令");
        copyBtn.getStyleClass().add("btn-soft");
        MotionEffects.attachButtonPress(copyBtn, reduceMotion);
        copyBtn.setOnAction(e -> {
            ClipboardContent cc = new ClipboardContent();
            cc.putString(codeStr);
            Clipboard.getSystemClipboard().setContent(cc);
            toastNotifier.accept(isEn ? "Copied command to clipboard" : "✅ 已复制命令到剪贴板");
        });

        HBox row = new HBox(10, codeLbl, copyBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(row);
        box.getStyleClass().add("g-subcard");
        box.setPadding(new Insets(10, 12, 10, 12));
        return box;
    }

    private VBox buildCalloutBox(List<String> lines) {
        VBox box = new VBox(5);
        boolean warning = lines.stream().anyMatch(l -> l.contains("⚠️") || l.contains("Anti-Divergence") || l.contains("防分叉"));
        String accent = warning ? "-app-warning" : "-app-accent";
        box.getStyleClass().add("g-subcard");
        box.setStyle("-fx-border-color: " + accent + "; -fx-border-width: 0 0 0 3.5; -fx-border-radius: 10;");
        box.setPadding(new Insets(10, 14, 10, 14));
        for (String l : lines) {
            box.getChildren().add(buildRichTextFlow(l, "-app-text-muted", 12.4));
        }
        return box;
    }

    private Node buildMarkdownTable(List<String> lines) {
        List<List<String>> rows = new ArrayList<>();
        for (String line : lines) {
            if (TABLE_SEP_PATTERN.matcher(line).matches()) {
                continue;
            }
            String body = line;
            if (body.startsWith("|")) {
                body = body.substring(1);
            }
            if (body.endsWith("|")) {
                body = body.substring(0, body.length() - 1);
            }
            String[] rawCells = body.split("\\|", -1);
            List<String> cells = new ArrayList<>();
            for (String c : rawCells) {
                cells.add(c.trim());
            }
            if (!cells.isEmpty()) {
                rows.add(cells);
            }
        }
        if (rows.isEmpty()) {
            return null;
        }
        int colCount = rows.stream().mapToInt(List::size).max().orElse(1);
        GridPane grid = new GridPane();
        grid.setStyle("-fx-border-color: -app-border; -fx-border-width: 1; -fx-border-radius: 10; "
                + "-fx-background-color: -app-bg; -fx-background-radius: 10;");
        double pct = 100.0 / colCount;
        for (int c = 0; c < colCount; c++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(pct);
            grid.getColumnConstraints().add(cc);
        }
        for (int r = 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            boolean header = (r == 0);
            for (int c = 0; c < colCount; c++) {
                String cellRaw = c < row.size() ? row.get(c) : "";
                String cleaned = cellRaw.replace("<br/>", "\n").replace("<br>", "\n");
                VBox cellBox = new VBox(buildRichTextFlow(cleaned, header ? "-app-text" : "-app-text-muted", 12.0));
                cellBox.setPadding(new Insets(8, 10, 8, 10));
                String bg = header ? "-fx-background-color: -app-hover;" : "";
                String border = r < rows.size() - 1
                        ? "-fx-border-color: transparent transparent -app-border transparent; -fx-border-width: 0 0 1 0;"
                        : "";
                cellBox.setStyle(bg + border);
                grid.add(cellBox, c, r);
            }
        }
        return grid;
    }

    private HBox buildListItem(String rawLine) {
        int leadingSpaces = 0;
        while (leadingSpaces < rawLine.length() && rawLine.charAt(leadingSpaces) == ' ') {
            leadingSpaces++;
        }
        String trimmed = rawLine.trim();
        String marker;
        String rest;
        if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
            marker = "•";
            rest = trimmed.substring(2).trim();
        } else {
            int dotIdx = trimmed.indexOf(". ");
            marker = dotIdx > 0 ? trimmed.substring(0, dotIdx + 1) : "•";
            rest = dotIdx > 0 ? trimmed.substring(dotIdx + 2).trim() : trimmed;
        }
        Label bullet = new Label(marker);
        bullet.setStyle("-fx-text-fill: -app-accent; -fx-font-weight: bold; -fx-font-size: 12.5px;");
        bullet.setMinWidth(18);
        TextFlow flow = buildRichTextFlow(rest, "-app-text-muted", 12.6);
        HBox.setHgrow(flow, Priority.ALWAYS);

        HBox row = new HBox(6, bullet, flow);
        row.setAlignment(Pos.TOP_LEFT);
        row.setPadding(new Insets(0, 0, 0, leadingSpaces >= 2 ? 18 : 2));
        return row;
    }

    private TextFlow buildRichTextFlow(String raw, String baseColorToken, double fontSize) {
        TextFlow flow = new TextFlow();
        flow.setLineSpacing(3.5);
        Matcher m = INLINE_TOKEN_PATTERN.matcher(raw);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) {
                flow.getChildren().add(styledText(raw.substring(last, m.start()), baseColorToken, fontSize, false, false));
            }
            if (m.group(1) != null) {
                flow.getChildren().add(styledText(m.group(1), "-app-text", fontSize, true, false));
            } else if (m.group(2) != null) {
                flow.getChildren().add(styledText(m.group(2), "-app-accent", fontSize - 0.3, true, true));
            } else if (m.group(3) != null) {
                flow.getChildren().add(styledText(m.group(3), "-app-accent", fontSize, true, false));
            }
            last = m.end();
        }
        if (last < raw.length()) {
            flow.getChildren().add(styledText(raw.substring(last), baseColorToken, fontSize, false, false));
        }
        return flow;
    }

    private static Text styledText(String value, String colorToken, double fontSize, boolean bold, boolean mono) {
        Text t = new Text(value);
        String family = (mono && AppFonts.isAsciiOnly(value))
                ? "-fx-font-family: \"" + AppFonts.MONO_FONT_FAMILY + "\";"
                : "";
        String weight = bold ? "-fx-font-weight: bold;" : "";
        t.setStyle("-fx-fill: " + colorToken + "; -fx-font-size: " + fontSize + "px;" + family + weight);
        return t;
    }

    private static ScrollPane wrapScroll(Node content) {
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return scroll;
    }

    private static VBox stepCard(String title, String badgeStyle, String bodyText, boolean highlight) {
        Label badge = new Label(title);
        badge.getStyleClass().add(badgeStyle);
        Label desc = new Label(bodyText);
        desc.getStyleClass().add("body-text");
        desc.setWrapText(true);
        desc.setLineSpacing(3.5);
        VBox card = new VBox(8, badge, desc);
        card.getStyleClass().add(highlight ? "g-card-accent" : "g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private static VBox platformCard(String name, String scopeTag, String details) {
        Label title = new Label(name);
        title.getStyleClass().add("section-title");
        Label scope = new Label(scopeTag);
        scope.getStyleClass().add("badge-soft");
        if (AppFonts.isAsciiOnly(scopeTag)) {
            scope.getStyleClass().add("mono-text");
        }
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(10, title, sp, scope);
        top.setAlignment(Pos.CENTER_LEFT);

        Label body = new Label(details);
        body.getStyleClass().add("muted-text");
        body.setWrapText(true);
        body.setLineSpacing(3.5);

        VBox card = new VBox(8, top, body);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private static VBox errorCard(String title, String badgeStyle, String details) {
        Label badge = new Label(title);
        badge.getStyleClass().add(badgeStyle);
        Label desc = new Label(details);
        desc.getStyleClass().add("muted-text");
        desc.setWrapText(true);
        desc.setLineSpacing(3.5);
        VBox card = new VBox(8, badge, desc);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private static Label mutedLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted-text");
        l.setWrapText(true);
        return l;
    }

    private static String loadEmbeddedGuide(String resourcePath) {
        try (InputStream in = GuideAndOnboardingView.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return "Missing resource: " + resourcePath;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "Failed to read: " + e.getMessage();
        }
    }

    private static final class DocSection {
        private final VBox container;
        private final Button tocBtn;
        private String searchableText = "";

        private DocSection(String title, VBox container, Button tocBtn) {
            this.container = container;
            this.tocBtn = tocBtn;
        }

        private VBox container() {
            return container;
        }

        private Button tocBtn() {
            return tocBtn;
        }

        private String searchableText() {
            return searchableText;
        }

        private void setSearchableText(String searchableText) {
            this.searchableText = searchableText;
        }
    }
}
