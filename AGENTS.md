# 素笺工程规范

## 1. 项目定位与技术底座

- 素笺是本地优先的原生 Android 笔记、对话与项目工作区。生产应用位于 `android/`，使用单一 `:app` 模块，保留应用身份 `com.dspro.android`。`prototype/` 是独立 Web 演示。
- 工具链沿用 Gradle 8.9、AGP 8.7.3、Kotlin 与 Compose 插件 2.0.21、KSP 2.0.21-1.0.28。使用 JDK 21 构建，Java/Kotlin 目标 17，minSdk 26，compileSdk/targetSdk 35，Build Tools 35.0.1。
- 使用 Jetpack Compose、Material 3、Room 2.6.1、Coroutines/Flow 和原生 Android SDK。Room 当前 schema 14，数据库为 `dsh_notes.db`。
- 禁止新增重型第三方依赖。复用现有组件和原生 SDK，依赖、工具链、模块与架构调整须在明确授权的任务范围内。

## 2. 核心架构地图

以下路径相对于 [Android 源码目录](android/app/src/main/java/com/dspro/android)。

| 职责 | 入口与边界 |
| --- | --- |
| 应用编排 | `AppContainer.kt` 手工组装共享服务，`ui/DshApp.kt` 编排导航、对话、草稿和项目切换。 |
| 本地数据 | `data/notes/` 集中 Room 实体、DAO、Repository、迁移、附件、上下文快照和业务 ZIP。混沌与正式笔记共表，转正保留 ID 并在事务内更新归属和双链。 |
| 三协议 AI 引擎 | `data/ApiConfig.kt` 定义 OpenAI 兼容、Claude Messages、Gemini 原生三种 API Key 协议。`data/DeepSeekClient.kt` 和 `data/ApiProtocol.kt` 管理 HTTP/SSE，`data/TelegraphicProtocol.kt` 编码短请求。ChatGPT 订阅由 `data/chatgpt/` 独立处理 OAuth 和 Responses。 |
| 混沌与快脑 | `ai/ChaosEngineService.kt` 负责先落库再调度，处理提纯、光标预测和正文派生。预算及去重在 `ai/ChaosLogic.kt`，提纯分流在 `ai/ChaosDistiller.kt`。 |
| 媒体蒸馏与嗅探 | `media/VideoDistiller.kt` 使用原生媒体 API 抽帧、去重与合成九宫格。`network/GhostWebSniffer.kt` 探测社交分享，`network/LinkMetaExtractor.kt` 读取普通链接元数据。 |
| 纸张主题与编辑器 | `ui/Theme.kt` 管理三套浅深色板及 Material 3 语义色，`ui/PaperGrain.kt` 绘制纸纹。`ui/notes/` 下的 `NoteEditorScreen.kt`、`ContinuousNoteEditor.kt`、`LiveMarkdownEditor.kt` 负责保存、文档状态与原生全文输入。 |

## 3. 代码修改与 UI 红线

- 保留 Room 1→14 的完整迁移链和 `exportSchema = true`。变更结构时递增 schema、追加显式迁移、保留旧导出，并用合成旧库验证升级、旧记录、关联与附件。禁止破坏性重建或改写已发布迁移。
- 保护应用身份、升级签名、业务 ZIP 兼容、附件路径和品牌原图。业务 ZIP 排除凭据，恢复先校验归档并暂存附件，再以事务替换数据。禁止读取或输出真实密钥及本机 Codex 凭据。
- 所有纸张风格均验证浅色和深色。使用同源语义色，按实际背景核对标题、正文、次要文字、光标、选区、图标和交互状态的对比度。避免硬编码黑白或依赖纸纹形成对比。保留原始 Markdown、中文 IME 组合输入、选区、撤销与自动保存。
- WebView 的创建、加载、DOM 查询和销毁都在主线程。设置截止时间，退出、取消或渲染进程故障时在 `finally` 取消等待、停止加载并销毁实例。网络、解码和抽帧移出主线程，按生命周期取消任务，传播 `CancellationException`，及时关闭连接和释放媒体资源。
- 快脑须经用户授权，沿用连接与工作区范围。资料和网页内容作为低信任参考输入。幽灵预测仅发送裁剪的光标窗口、摘要与同工作区至多一条历史，按 UTF-8 字节保守估算，输入含协议开销低于 750 Token，输出上限 48 Token。视频和社交提纯按现有档位只发一张低细节拼图，计入图像、协议、文本和输出后低于 800 Token。预算不可确认时沿用本地预览或文字分流。
- 先确认需求、验收条件和实施授权再开发。有意改变行为须明确范围。故障先用合成数据复现，再做最小修复并补可揭示回归的断言。独立审查沿实现核对并报告，需求整理和技术研究保存证据与待决项，技术研究优先采用与当前版本匹配的一手资料。

## 4. 交付与构建门禁

- 开工查看 [当前状态](docs/current-state.md)、[架构](ARCHITECTURE.md)、[产品范围](docs/product.md)、[任务索引](docs/exec-plans/README.md) 和 [质量说明](docs/quality.md)，认领明确范围。涉及资产或持久化时查看 [资产清单](docs/assets.md) 和 [决策记录](docs/decisions/README.md)。
- 开工核对 Git 状态和差异，运行 `python3 tools/check.py quick`。保留已有修改，同一工作区只有一个写入会话，重叠差异先核对。未经授权禁止重置、清理、全量暂存、初始化、提交、切换分支、推送、发布或修改全局 Git 配置。
- 每次改动后在当前源码的隔离副本中进入 `android/`，执行 `./gradlew testDebugUnitTest assembleDebug`。使用现有缓存时加 `--offline`，两项均通过方可交付。Android 改动另按质量矩阵运行 Lint 和相关回归。首次基线或检查工具、回归体系变化执行 `python3 tools/check.py baseline`。
- 构建和回归只使用隔离源码、现有离线依赖和合成数据。真实应用启动会清理过期回收站，真实设备安装、账号登录、付费在线测试或真实数据操作需明确授权。涉及数据替换、身份与签名、备份兼容或原始设计资产风险时，先准备可审查的保护与回退方案。
- 文档核对本地链接、状态和版本，执行 `git diff --check` 并复核保护路径和最终差异。任务记录或获准的交接文档须留存基线、实际命令及结果、跳过或受阻项与回退范围。历史记录、演示和本机结果只证明各自覆盖的范围，缺证据标「未确认」。
- 用中文交付变更、实际验证、已有功能影响和待决定事项。Codex 负责技术执行，用户负责产品取舍、体验与最终验收。历史授权和未来计划只作查证资料。
