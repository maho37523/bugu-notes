# Android 编辑器内嵌 AI 协作

2026-11-19，待体验验收，已释放写入。本聊天 Codex 负责实施与集成。用户给出 Delta Spec，明确要求在当前 Android 单模块实施并编译。工程基础之外的授权仅覆盖本次编辑器、内嵌对话和独立对话存笔记的变更。

起点为 `codex/chatgpt-subscription-login` / `56e10de` 的当前工作树。暂存区为空，编辑器、对话和工程文档已有历史修改。前序任务记录已释放相关写入范围，可见项目会话仅本任务活跃。开工 quick 通过。同源开工快照和指纹在 `.engineering/reports/editor-collaboration-20261119/`。

1. 合并编辑器顶部操作并调整排版，保留 Markdown 工具和原生选区。抽屉用独立输入及会话状态，复用对话界面与模型设置。
2. 用按下按钮时的正文及选区建立发送快照，复用发送确认和生成保存。应用前核对目标位置，通过现有 NoteDocument 提交并提供 4 秒撤销。独立对话的回复可以直接存为新笔记并打开。
3. 在隔离副本编译、构建、执行 Lint 和相关离线回归，按现有条件验证合成界面。Room 表、迁移、备份协议、网络协议、依赖和原生输入同步及保存防抖不在改动范围。真机、真实数据和线上发送未获授权。

回退仅逆向本轮增量，保留开工已有修改和后续独立改动。

## 实施与文件

| 路径 | 本轮改动 |
| --- | --- |
| `android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt` | 极简顶栏、标题与元信息、按压时快照、55%／90% 抽屉和四秒撤销。保存与重试依旧由原链处理。 |
| `android/app/src/main/java/com/dspro/android/ui/notes/ContinuousNoteEditor.kt` | 静默 Markdown 工具、固定 AI 胶囊与正文区域的浮动提示位置。 |
| `android/app/src/main/java/com/dspro/android/ui/notes/LiveMarkdownEditor.kt` | 16.5 sp 正文、27 sp 行高与主题正文色。 |
| `android/app/src/main/java/com/dspro/android/ui/notes/NoteCollaboration.kt` | 捕获原始 Markdown 和反向选区，验证目标，计算四种写入与 UTF-16 光标。 |
| `android/app/src/main/java/com/dspro/android/ui/ChatScreen.kt` | 复用消息列表和输入框，增加抽屉的模型、范围及回复操作，独立对话显示存笔记按钮。 |
| `android/app/src/main/java/com/dspro/android/ui/DshApp.kt` | 提交协作上下文、发起原有发送确认与生成，保护独立草稿；独立回复保存后打开笔记，保留来源位置。 |
| `android/app/src/main/java/com/dspro/android/data/notes/ContextSnapshotService.kt` | 用打开抽屉时的内容构建现有格式的快照。文本仍按每篇最多 6,000 个 UTF-16 单元的现有规则计入请求。 |
| `android/app/src/main/java/com/dspro/android/data/notes/ChatRepository.kt` | 原子保存协作会话及首轮消息，保留普通临时草稿，后续回合核对会话项目。 |
| `android/app/src/androidTest/java/com/dspro/android/testing/BackgroundFeatureChecks.kt` | 复用本机 TLS SSE 夹具，覆盖实体界面、快照和自动保存。 |
| `android/app/src/androidTest/java/com/dspro/android/testing/ChatGptInstrumentation.kt` | 接入合成设备测试模式。 |
| `tools/regression/chatgpt/android_callback.py` | 从现有模拟器身份检查入口运行协作用例。 |
| `tools/regression/editor018/Editor015.kt` | 增加反向选区、emoji、四种写入、过期范围与撤销断言。 |
| `tools/regression/lifecycle019/Test.kt` | 增加固定快照、字数上限、首轮原子回滚和普通草稿保留断言。 |
| `tools/regression/quality_closure_ui.py` | 适配笔记顶栏、抽屉、固定按钮、直接存笔记和版本历史的新路径。 |
| `docs/current-state.md`、`docs/product.md`、`docs/quality.md` | 更新当前候选行为与检查入口。 |
| `docs/exec-plans/README.md`、`docs/exec-plans/T-20261119-editor-collaboration.md` | 登记任务、证据和交接。 |

同一次笔记编辑期间关闭后重开可继续协作，已发送的会话与回复按原有机制保存在目录。发送履历继续包含这次协作的对话消息，笔记资料仅附带当前请求选用的快照。项目指令沿用现有规则，协作抽屉未自动加入项目知识库和记忆。写入后若正文又有编辑，四秒提示里的撤销会让位给普通编辑历史，避免覆盖后续内容。

## 实际验证

- JDK 21、SDK 35、Gradle 8.9 离线缓存。开工独立编译与最终全新隔离构建均实际执行 Kotlin 编译。逐条匹配警告后，两边均为原有 8 条，新增 0 条，编译错误 0 条。开工日志为 `.engineering/reports/editor-collaboration-20261119/before-compileDebugKotlin.log`，最终实际编译与构建日志为 `.engineering/reports/20261119-112843-937668/build.log`。最终同源副本另执行 `./gradlew compileDebugKotlin --offline --no-daemon`，日志为 `delivery-compileDebugKotlin.log`。
- `GRADLE_USER_HOME=/private/tmp/bugu-quality-offline-gradle.KFL5Lm python3 tools/check.py baseline` 退出 0。构建、Lint、工具自检、迁移、生命周期、编辑器、网络、ZIP 和历史迁移均通过，Room 11 导出一致。Lint 为 0 错误、5 条既有警告。最终 Android 生产包的 SHA-256 为 `5e10ddb9c0ed50fca612df3c4b64733e5726dba9d0e13d7b62178658b055437f`。执行目录、输入校验与各步结果在 `.engineering/reports/20261119-112843-937668/summary.json`。
- Android 15 合成模拟器显示为 1080 × 2400。抽屉半屏时上沿为 y=1080，上拉后为 y=240，由此测得 55% 和 90% 的可见高度。手工触摸确认模型选择器以及键盘弹出后输入正文、发送按钮可见。截图和界面树在 `.engineering/reports/editor-collaboration-20261119/sheet-geometry/` 与 `sheet-ime/`。未验收真实中文输入法或真实服务商。
- Android 15 合成设备 `BuguSmokeEditorCollab35` 对最终同哈希包执行 `android_callback.py --editor-collaboration --synthetic-tls`，退出 0。验证两轮本机 HTTPS 流式生成、锁定片段和切换全文的请求数据、精确替换、500 毫秒链路落盘、撤销和提示到期、追加、两个独立草稿和直接存笔记返回。报告在 `.engineering/reports/editor-collaboration-20261119/device-final-pass/summary.json`。前一候选的导航、旋转重建、工具条固定、取消协作、直接存笔记、目录新建和手动版本故障重试分别在 `quality-ui-final/` 和 `remaining-ui/` 通过，最终变更是对话导航忙时禁用直接存笔记按钮，最终设备闭环覆盖该入口。
- 最终核对 16 个受保护文件的指纹，原生 `MarkdownInput.sync`、`NoteDocument` 和 500 毫秒保存段逐段与开工副本一致。文档检查和 `git diff --check` 退出 0。

## 交接

未提交和发布。最终增量补丁与指纹在 `.engineering/reports/editor-collaboration-20261119/current-change.patch` 与 `integrity.json`。回退仅逆向本轮补丁并保留后续修改。构建、专用合成模拟器与独立 ADB 已退出，本聊天已停止写入。余下为真机观感、真实中文输入法及真实模型体验验收。

2026-11-19 调试包交付。归档路径为 `.engineering/apk/Bugu-Notes-v0.6.4-AI-Collaboration-debug.apk`。已核对当前 Android 源码与最终基线输入一致，归档包与合成设备验收包 SHA-256 一致，Android v2 调试签名验证通过。版本为 0.6.4 / 22。
