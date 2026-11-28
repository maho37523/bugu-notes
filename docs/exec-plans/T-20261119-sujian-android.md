# 素笺 Android 品牌与阅读体验

2026-11-19。待体验验收，离线基线和 Android 15 合成设备验证通过。本聊天 Codex 负责 Android 界面、品牌资源、外观偏好和相关回归及交接。用户提供已确认的 Delta Spec 并明确要求实施。应用身份、Gradle 依赖、Room 12、备份兼容和编辑保存协议属于保护范围。

起点为 `codex/chatgpt-subscription-login` / `56e10de` 的当前工作树。暂存区为空，工作树已有未提交修改和新增文件。相关任务已释放写入，项目聊天中仅本任务活跃。源码、旧资源和文档前副本及 SHA-256 保存于 `.engineering/reports/sujian-20261119/`。开工 quick 通过。

先接通矢量品牌和字体偏好，再调整独立对话、启动偏好、编辑器边界与语法指南。验收覆盖四处标识、三种字体即时与重启生效、明暗纸感、对话与单次点选、收键盘、附件边界和全部指南示例。按质量规则使用离线隔离构建、既有回归及专用合成 Android 设备。回退仅逆向本任务差异。

## 实施与兼容性

- 桌面和通知显示名、浏览器授权回调、侧栏与关于页改用素笺。启动图标、主题图标、页内徽标和状态栏单色图标共用折纸和笔尖轮廓。旧品牌的八张运行时位图迁入设计归档，字节与开工基线相同。原品牌设计原图仍在原路径。
- 外观设置默认霞鹜文楷。出版宋体标题使用 Noto Serif SC 变量字体的 400 和 700 字重，正文沿用系统无衬线。两份完整字体合计约 48.7 MiB，数据自带且可离线加载，补充字形由 Android 系统字体兜底。字体和两份 OFL 1.1 授权文本随 APK 打包。[霞鹜文楷项目](https://github.com/lxgw/LxgwWenKai) · [Noto Serif SC 字体目录](https://github.com/google/fonts/tree/main/ofl/notoserifsc)
- 独立对话用单行等高顶栏、纸面消息和悬浮输入舱。历史上下文本来存于用户消息，展示时读取同一轮的原快照。代码块复制使用原代码，原回复复制、旧版存笔记、引用定位和对话设置沿用现有入口。模型点选应用并关闭，手动模型 ID 和当前模型的思考设置保留各自操作。半屏笔记协作沿用紧凑单行输入和原有回复写入操作。独立对话的返回箭头在草稿就绪后可用。
- 全新安装和旧设置中没有启用「启动对话」的情况默认进目录。旧版已开启「启动对话」的选择继续生效。新版支持显式选择编辑、目录或对话。
- 编辑器离开前统一清除原生与 Compose 输入焦点。正文与附件选框裁剪在编辑视口内。指南示例在当前选区末尾插入并可撤销。沿用原有全文 EditText、NoteDocument、500ms 保存延时、Room 12 和 ZIP 兼容格式。

## 完整文件清单

下列路径以项目根为基准。搬移的图片在原位置移除并在归档中保留原字节。

### 外观与持久化

接通外观 Flow、正文及标题字体、纸张颜色和确定性纸纹。

- `android/app/src/main/java/com/dspro/android/AppContainer.kt`
- `android/app/src/main/java/com/dspro/android/MainActivity.kt`
- `android/app/src/main/java/com/dspro/android/ui/Theme.kt`
- `android/app/src/main/java/com/dspro/android/ui/PaperGrain.kt`
- `android/app/src/main/java/com/dspro/android/ui/Screens.kt`
- `android/app/src/main/java/com/dspro/android/ui/Components.kt`

### 标识和通知

品牌文案、单色状态图标与启动矢量。

- `android/app/src/main/java/com/dspro/android/background/AppNotifications.kt`
- `android/app/src/main/java/com/dspro/android/background/NoteReminderScheduler.kt`
- `android/app/src/main/java/com/dspro/android/data/chatgpt/ChatGptAccounts.kt`
- `android/app/src/main/java/com/dspro/android/data/chatgpt/ChatGptOAuth.kt`

### 独立对话和冷启动

顶栏、消息、输入舱、模型选择和启动偏好。

- `android/app/src/main/java/com/dspro/android/ui/DshApp.kt`
- `android/app/src/main/java/com/dspro/android/ui/ChatScreen.kt`
- `android/app/src/main/java/com/dspro/android/ui/ChatModelPicker.kt`
- `android/app/src/main/java/com/dspro/android/ui/MarkdownParser.kt`
- `android/app/src/main/java/com/dspro/android/ui/WorkspacePreferences.kt`

### 原生编辑与指南

键盘、绘制边界、Markdown 排版及样例插入。

- `android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt`
- `android/app/src/main/java/com/dspro/android/ui/notes/ContinuousNoteEditor.kt`
- `android/app/src/main/java/com/dspro/android/ui/notes/LiveMarkdownEditor.kt`
- `android/app/src/main/java/com/dspro/android/ui/notes/MarkdownGuideSheet.kt`

### Android 资源与字体授权

- `android/app/src/main/assets/font-licenses/lxgw-wenkai-OFL.txt`
- `android/app/src/main/assets/font-licenses/noto-serif-sc-OFL.txt`
- `android/app/src/main/res/drawable/ic_launcher_background.xml`
- `android/app/src/main/res/drawable/ic_launcher_foreground.xml`
- `android/app/src/main/res/drawable/ic_sujian_mark.xml`
- `android/app/src/main/res/drawable/ic_sujian_notification.xml`
- `android/app/src/main/res/font/lxgw_wenkai_regular.ttf`
- `android/app/src/main/res/font/noto_serif_sc_regular.ttf`
- `android/app/src/main/res/mipmap-anydpi/ic_launcher.xml`
- `android/app/src/main/res/values/strings.xml`

### 旧品牌位图原位置

- `android/app/src/main/res/drawable-nodpi/bugu_logo_dark.png`
- `android/app/src/main/res/drawable-nodpi/bugu_title.png`
- `android/app/src/main/res/drawable-nodpi/bugu_title_dark.png`
- `android/app/src/main/res/mipmap-hdpi/ic_launcher.png`
- `android/app/src/main/res/mipmap-mdpi/ic_launcher.png`
- `android/app/src/main/res/mipmap-xhdpi/ic_launcher.png`
- `android/app/src/main/res/mipmap-xxhdpi/ic_launcher.png`
- `android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png`

### 旧品牌位图归档位置

- `design/brand-legacy/bugu_logo_dark.png`
- `design/brand-legacy/bugu_title.png`
- `design/brand-legacy/bugu_title_dark.png`
- `design/brand-legacy/launcher-hdpi.png`
- `design/brand-legacy/launcher-mdpi.png`
- `design/brand-legacy/launcher-xhdpi.png`
- `design/brand-legacy/launcher-xxhdpi.png`
- `design/brand-legacy/launcher-xxxhdpi.png`

### 回归与项目文档

- `android/app/src/androidTest/java/com/dspro/android/testing/BackgroundFeatureChecks.kt`
- `design/README.md`
- `design/SHA256SUMS`
- `docs/assets.md`
- `docs/current-state.md`
- `docs/exec-plans/README.md`
- `docs/exec-plans/T-20261109-code-debt-review.md`
- `docs/exec-plans/T-20261119-sujian-android.md`
- `docs/product.md`
- `tools/regression/chatgpt/Test.kt`
- `tools/regression/editor018/Markdown018.kt`

## 2026-11-19 验证

- 最终离线基线在独立源码副本上完成。JDK 21、SDK 35、Gradle 8.9 和既有缓存。编译、主包、测试包、Lint、迁移、生命周期、编辑器、网络、ZIP 和历史迁移全部通过。Room 12 schema 与开工导出逐字节一致。Lint 0 错误、5 条既有警告。报告位于 `.engineering/reports/20261119-184614-007446/summary.json`。
- 在同一副本独立执行 `./gradlew compileDebugKotlin --offline --no-daemon`，退出 0。日志位于 `.engineering/reports/sujian-20261119/compileDebugKotlin.log`。生产 Kotlin 与资源 XML 无「布谷」文案。调试包仍是 `com.dspro.android` / `0.6.4 (22)`，Android v2 签名校验通过。最终 APK SHA-256 为 `4fa4ba22be17133af73bb830452113e46036591ab3e8e77311ab75ca39d3b9d9`。
- Android 15 专用合成设备验证全新启动、浅深色侧栏标题边界一致、关于页标识、三款本地字体及重启记忆、Markdown 指南两个入口、样例落库、主动收键盘和编辑返回目录后的键盘状态。独立对话验证 320 dp 窄屏顶栏、无重叠的返回与新建、折叠展开、引用来源、代码标签和复制入口、回复操作行及资料菜单。截图、界面树和所装 APK 哈希位于 `.engineering/reports/sujian-20261119/release-ui/`。
- 前置检查中修正了缓存绘图尺寸作用域、字体 API opt-in、裁剪导入及旧品牌测试断言。模拟器切换为稳定版 Host 图形，使用新建的合成设备完成测试。协作补测更新了新版面板和存笔记按钮的断言，并调整共享界面在半屏中的高度。
- 相同 APK 通过已配置连接的单点切模、原生附件窄屏布局和图像缩放、原生组合输入协议，以及半屏笔记协作的发送、选区回写、撤销、话题重开和独立对话存笔记。证据目录分别为 `release-model`、`release-native-attachment` 与 `release-editor-collaboration`。
- 相同 APK 通过环回 HTTPS 后台生成、完成通知打开对话和返回原对话、取消时保留部分回答，以及精确闹钟和打开笔记。系统实际收到的完成通知及其公开版本、提醒通知均使用新的单色图标。早期复测在草稿尚未恢复时点击了内部图标节点，末次测试等待可点击的返回按钮后通过。最后的断言定位调整单独重编测试 APK 并执行 Lint，生产源码与完整基线逐字节一致。证据见 `release-background-action` 和 `final-test-build.log`。
- 物理返回键先关闭 IME，再退出编辑器。编辑器更多菜单进入设置也会收起 IME。对应证据位于 `release-editor-back`。

真机、实际中文输入法和线上模型体验仍待验收。本次使用合成数据和环回服务，应用版本及身份沿用既有配置。

回退时审查 `.engineering/reports/sujian-20261119/current-change.patch` 并对照 `files.json` 恢复本轮文件，历史位图按 `integrity.json` 对应回原位置。保留开工已有改动。未提交或发布，隔离构建、专用模拟器及独立 ADB 均已退出，本聊天已释放写入。

2026-11-19 按用户要求归档调试包为 `.engineering/apk/Sujian-v0.6.4-debug.apk`。当前生产构建输入与已验收基线一致。归档包与 Android 15 合成设备验收包逐字节一致，Android v2 签名校验通过。包名为 `com.dspro.android`，版本为 0.6.4 / 22。
