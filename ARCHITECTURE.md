# 架构

## Feature Map

路径均相对于 `android/app/src/main/java/com/dspro/android/`。

| 用户功能 | 代码入口 |
| --- | --- |
| 笔记主页 / 归档列表 | `ui/LibraryScreen.kt`、`ui/DshApp.kt` |
| 黑洞模式 | `ui/chaos/ChaosModeScreen.kt`、`ui/MainShell.kt` |
| 侧边抽屉 / 回收站 | `ui/MainShell.kt`、`ui/Sidebar.kt`（`WorkspaceSidebar`）、`ui/notes/TrashScreen.kt` |
| 纸面编辑器 / 块级图文 | `ui/notes/NoteEditorScreen.kt`、`ui/notes/ContinuousNoteEditor.kt`、`ui/notes/NoteBlockFlowBody.kt` |
| 图片缩放画廊 | `ui/notes/NoteGalleryViewer.kt`、`ui/components/ZoomableImageView.kt` |
| 逐字稿抽屉 | `ui/notes/TranscriptSheet.kt` |
| 链接与抖/红解析 | `network/LinkMetaExtractor.kt`、`ShortVideoLinkParser.kt`、`DouyinXhsShareUrls.kt` |
| 前台破盾 WebView | `ui/chaos/ForegroundMediaExtractDialog.kt`、`network/PlatformWebView.kt` |
| 已保存网页会话 | `network/PlatformCookies.kt`、`ui/settings/PlatformPassportDialog.kt` |
| 音频切片与双轨 ASR | `media/asr/CloudAsrEngine.kt`、`UnifiedTranscriptRouter.kt` |
| 统一模型连接池 | `data/UnifiedAiConnection.kt`、`AppContainer.kt`、`ui/AiModelConnectionScreen.kt` |
| 灵感对话 / 作用域 | `ui/ChatScreen.kt`、`data/WorkspaceHarnessProtocol.kt`、`data/notes/WorkspaceHarnessService.kt` |
| 全局设置 | `ui/Screens.kt`（`SettingsScreen`） |

基准：2026-11-06 只读审计及本轮源码复核。工程状态及证据来源见 [current-state](docs/current-state.md)，功能边界见 [product](docs/product.md)。

## 当前架构

原生 Android 与 Web 演示是两套独立实现。Android 只有一个 Gradle `:app` 模块；`ui`、`data`、`data/notes` 是包边界，不是独立构建模块。Kotlin、Compose、Material 3、Room、Coroutines/Flow 和手写 HttpURLConnection/SSE 构成当前实现，未发现独立后端。

入口由 [Manifest](android/app/src/main/AndroidManifest.xml) 指定：[DsApplication](android/app/src/main/java/com/dspro/android/DsApplication.kt) 创建 [AppContainer](android/app/src/main/java/com/dspro/android/AppContainer.kt)，[MainActivity](android/app/src/main/java/com/dspro/android/MainActivity.kt) 渲染 [DshApp](android/app/src/main/java/com/dspro/android/ui/DshApp.kt)。容器手工组装共享数据库、Repository、上下文、搜索、导入及备份服务。笔记列表有 ViewModel；聊天和跨屏业务主要在根 Compose 函数编排。不能据历史方案声称已采用统一 MVI、Navigation Compose 或 DataStore。

```mermaid
flowchart TD
    App[DsApplication] --> Container[AppContainer]
    Main[MainActivity] --> UI[DshApp / 各业务界面]
    Container --> Services[Repository / 业务服务]
    UI --> Services
    Services --> DAO[Room DAO]
    DAO --> DB[(dsh_notes.db / schema 15)]
    UI --> Context[ContextSnapshotService]
    Context --> Notes[NotesRepository]
    UI --> Network[Chat Completions / Claude Messages SSE / DeepSeek 搜索]
    Network --> API[外部 API]
    UI --> Files[私有附件目录 / PDF 文本提取]
    Services --> Backup[BackupService / ZIP Codec]
    Backup --> Files
    Backup --> Archive[用户备份文件]
    Web[独立 Web 演示] --> Local[localStorage / 内置模拟数据]
```

### 数据流

- 笔记输入经 NoteDocument，延迟保存到 Repository 和 DAO，更新正文及链接；版本另存 revisions。证据：[编辑器界面](android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt)、[Repository](android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt)。
- 聊天校验配置及引用，固定笔记/附件快照，保存消息及草稿状态，再组合历史、项目指令、记忆和可选搜索资料，接收 SSE 并保存增量。v0.3.0 Claude 和终态处理已有离线候选代码；设备及在线验收尚未确认。v0.4.0 目录实体已增加项目与父目录 scope，并统一写入校验；schema 迁移、旧备份转换和界面改动的离线证据见 [实施任务](docs/exec-plans/T-20261107-v040-implementation.md)。
- 备份恢复先校验归档与关系、暂存附件，再在数据库事务内替换业务表和路径，提交后清理旧附件。证据：[BackupService](android/app/src/main/java/com/dspro/android/data/notes/BackupService.kt)。

### 耦合点

DshApp 同时负责导航、请求、草稿、附件及内容生命周期（审计时 2,097 行）。Repository 通过同一数据库访问其他领域 DAO；删除文件夹影响笔记、对话和临时草稿，删除项目移动内容并删除项目记忆。备份直接依赖 14 张表及上下文 JSON。Markdown 规则分布于编辑转换、解析和渲染；上下文拼装也有多处实现。完整符号级循环依赖分析尚未进行，循环依赖状态为「未确认」。

## 目标架构方向（待后续实施，不是已落地状态）

先保持现有技术栈与单模块，建立可复现质量基线，再按已存在职责明确聊天/草稿、编辑器、持久化与备份的接口；一次只整理一条可回归链路。是否拆 Gradle 模块、采用何种新模式均未决定，不在本阶段预设。具体顺序和验收见 [执行计划](docs/exec-plans/000-project-reboot.md)。

上述耦合链同时是多会话协调和测试选择边界，执行 [会话规则](docs/workflow.md) 与 [质量矩阵](docs/quality.md#按变更选择检查)。先用现有脚本验证行为，不以建立新框架或搬目录作为重启完成条件。

## 已确认约束

- 应用身份 `com.dspro.android`、数据库名 `dsh_notes.db`、历史迁移 1→15 及备份兼容性必须保护；schema 9 的目录映射按 scope 拆分旧共享目录，具体验收证据见 v0.4.0 实施任务。
- Room 当前 `exportSchema=true`，仓库保留 11 至 15 的导出。证据：[NotesDatabase](android/app/src/main/java/com/dspro/android/data/notes/NotesDatabase.kt)。
- 应用启动调用 `cleanupTrash(30)`；不能在真实用户数据上把启动当作只读检查。
- 完整业务备份排除 API 配置，恢复是替换而非合并。见 [ADR-0001](docs/decisions/0001-backup-excludes-api-config.md)。
- Web 原型不是原生生产能力；真实模型、搜索与设备交互尚无本轮端到端验证。

## v0.5.0 分支中的订阅认证边界

仍是单模块与手工 AppContainer 组装。小型 `ChatClient` 接口承接既有 DeepSeekClient 和新增 ChatGptClient；根 UI 继续固定请求配置快照。ChatGPT 配置仅保存所选注册 ID 等非令牌设置，实际凭据由独立 `ds_chatgpt_secure` 加密偏好保存并排除系统备份/设备迁移，不进入 Room 或业务 ZIP。

`data/chatgpt` 负责一次性 loopback/PKCE/state/nonce、官方 JWKS/RS256、账号与注册绑定、原子令牌更新、退出撤销，以及固定官方 Responses 请求和终态解码。系统浏览器授权中的可选 id_token_hint 在 Android 端省略，避免令牌进入 Intent URL 日志；返回账号仍须与所选注册绑定一致。模型列表按账号读取，订阅失败不自动路由到 API Key。没有新增后端、模型 SDK、数据库迁移或架构框架；在线与移动端生命周期的实际覆盖见 [任务](docs/exec-plans/T-20261107-chatgpt-login-implementation.md)。

0.5.1 使用共享小型模型能力规则服务聊天框和协议编码；公开目录保留可选 supported_reasoning_levels，缺失字段兼容旧加密注册记录。思考偏好按 provider/model/ChatGPT registration 分开保存，不进入 Room；Chat Completions、Claude output_config 和 Responses reasoning 各按对应协议编码。

## v0.6.0-dev 候选增量

沿用单模块、Compose、Room及手工组装，无新依赖。项目实体新增可空knowledgeFolderId和排除JSON，schema9→10为additive迁移；旧备份转换默认无关联，不为旧项目自动建目录。ContextSnapshot增加可选知识库目录说明，仍兼容旧version1快照；实际正文作为reference user内容提供，重试解码原快照。

NoteAttachmentFiles使用现有AttachmentEntity，以attachment:UUID引用私有副本；FileProvider仅开放attachments子目录的按次只读授权。复制笔记在事务内重写附件ID及全部版本引用，物理文件共享且不立即清理。便携ZIP导出将ID转为相对文件路径，业务备份仍整体打包附件并在恢复后重映射路径。

WorkspacePreferences保存非敏感的启动/位置/列表偏好，发送确认另按本地对话和目标保存资料范围，不进入业务ZIP。ApiModelCatalog显式刷新目录、拒绝重定向、限制响应大小并处理Claude分页；目录/静态规则由同一个能力函数服务界面和编码。RequestContext集中组装原有项目指令及适用记忆，不扩展全局范围。编辑器软断行仅在视觉转换中增加机会，使用可逆UTF16映射，原文仍为唯一保存/复制来源。验收与限制见 [任务](docs/exec-plans/T-20261107-creation-workspace.md)。

### v0.6.2 连续输入边界

Compose 通过 AndroidView 容纳单个 MarkdownInput/EditText，NoteDocument 继续保存全文 TextFieldValue（UTF-16选区/composition）、撤销和原文；原生 Spannable 只负责显示。表格内部显示换行等长映射不改 Editable 或数据库，附件仍走稳定ID/私有副本链，图片显示缓存限制16MiB。没有新增编辑器依赖或WebView，数据/迁移/业务ZIP协议不变。文件夹搜索复用现有文件夹/项目Flow、打开前重验；临时对话创建时间仅用独立偏好保存固定文本。实施与验收见 [v0.6.2任务](docs/exec-plans/T-20261108-v062-implementation.md)。

### v0.6.3 附件编辑边界

选择器请求绑定笔记 ID、NoteDocument 实例、正文修订和 UTF-16 选区。复制前、登记元数据前和插入前重验请求，失效或取消时清理本次尚未引用的副本。正文编辑成功后由原保存入口提交，保存重试复用原附件 ID。私有副本被其他附件记录共用时保留文件。恢复前快照与手动历史沿用 Room 版本记录。

原生编辑器用整行宽度的替换 span 布局附件，按原生布局的行和卡片范围识别点击，并用原文偏移处理边界选区。旧行内引用在显示时换行，数据库仍保存原文。图片缓存和显示高度有上限。测试范围及证据见 [v0.6.3 实施任务](docs/exec-plans/T-20261109-v063-implementation.md)。


### Android 真机反馈首批边界

发送确认依据将交给传输层的历史、引用、项目指令、记忆和附件分类。本地偏好记录对话最近使用的目标和已批准范围，恢复业务备份后重新核对。订阅和 API 沿用各自现有路由。共享目录树负责候选范围与路径，Repository 在移动事务内重读目标和祖先。

图片宽度扩展存于单个 Markdown 附件引用的替代文字末尾，例如 `![图片 {bugu-width=65%}](attachment:id)`，范围 20%–100%，默认全宽。原生编辑器拖动只绘制预览，提交由 NoteDocument 写入原文并进入撤销栈。版本、复制与业务备份随正文保留；便携 ZIP 导出转换实际引用节点并移除扩展，代码字面内容按原文保留。Room 与业务 ZIP 沿用现有版本。见 [首批实施任务](docs/exec-plans/T-20261109-android-feedback-implementation.md)。


### Android 生成服务与笔记闹钟候选

Room 10→11 增加可空的对话设置、助手协议归属、错误与活动尝试字段，并加入 `note_reminders`。生成的固定请求快照只在进程内有限缓存。凭据仍走安全配置。前台服务使用会话、消息与尝试 ID 核对写入所有权，数据库恢复前停止生成并等待终态。UI 观察消息行，离开页面只持久化输入草稿。冷启动将遗留活动状态转为中断。业务 ZIP 包含会话设置、协议归属和提醒规则，排除活动尝试和系统排期。

提醒规则表达当地日期或每周星期和时间。设备的精确闹钟以规则修订、随机排期代次与到期时间匹配广播。业务恢复撤销旧排期并基于当前库重算，失败时按原库重算。通知的定位数据只有内容类型及 ID，锁屏使用公开版本。详见 [P4–P7 实施任务](docs/exec-plans/T-20261109-android-feedback-p4-p7.md)。

### 质量整改候选

BackupPayload 共用真实表、草稿和图片快照的归档投影，接收事务与业务 ZIP 导出用同一容量限制；新笔记尚未落库的附件使用进程内临时预留，登记失败释放。AttachmentTransfers 串行接收和逐块限量，ChatAttachmentFiles 限制文本读取与 PDF 提取；DshApp 在打开选择器前捕获项目/会话/草稿代次/操作序号，切换、恢复和销毁使旧操作失效。新附件提交草稿成功后才替换显示，拒绝或失效只清理本次新副本。

AttachmentRecovery 将原文件导出并双向核对 SHA-256 和字节数；用户明确处理后用原附件 JSON 做比较更新，仅移除对应草稿引用，不删除原件或改正文。笔记、版本和消息附件只提供保全清单，不在此批量改写其归属。

DshApp 的 `workspaceChange` 在互斥保护下保存对话草稿，编辑器先保护正文；失败保留原现场和可重试动作。`WorkspaceLocation` 仅保留导航 ID、搜索条件和阅读位置，正文及草稿依旧从数据库恢复。来源栈支持跨项目和双链按层返回。导航状态只用于当前活动与系统重建，不进入业务 ZIP。

整篇讨论复用笔记 ID 和 `ContextSnapshotService`。发送清单与确认比较同一上下文和实际请求，消息保留稳定来源 ID 与可选片段来源字段，旧快照仍按 version 1 读取。整理回复使用固定提交 ID；追加或插入与旧正文版本共用事务。临时草稿保留时把项目内的设置和原附件引用带入已存在的会话及草稿表，随后重新建立临时槽位。该批为 schema 11 / 14 表和 ZIP 外层 version 1，没有新增依赖；实际覆盖和待验收项见 [实施记录](docs/exec-plans/T-20261116-quality-closure-implementation.md)。

## 统一回收站

笔记与黑洞共用 Room 的 `notes` 表。`isChaosEntry` 标记来源，分组与位置继续由 `projectId`、`folderId` 表示。14→15 迁移回填 `isDeleted`，活动列表和检索按软删除状态过滤。移入回收站会停止对应整理任务，保留附件和关联。彻底删除在事务内移除记录与关联，随后清理无其他引用的私有媒体。应用启动及打开回收站时清理满 30 天的条目。业务 ZIP 外层保持 version 1。见 [Wave 2 实施记录](docs/exec-plans/T-20261121-delta-v092.md)。

## 笔记协作会话归属

Room 12 以带索引的 `chat_sessions.boundNoteId` 关联笔记。创建、首条发送及新开话题经 Room 事务串行处理；首次发送可在同一事务保存空白笔记。永久删除笔记会清除关联话题、消息与对话草稿。独立列表及搜索在 DAO 层筛除已绑定行，按 ID 的生成写入保留对编辑器协作的支持。业务 ZIP 外层仍为 version 1，导出数据库版本为 12。迁移与验证见 [第二阶段任务](docs/exec-plans/T-20261119-note-collaboration-binding.md)。

## 独立对话的工作区 AI Harness

灵感对话由流式守卫识别自定义工具协议、DeepSeek DSML 和常见模型工具标签。模型返回完整轮次后才执行工具，每次请求至多执行五次。工具轮正文留在缓冲区，目录、正文摘录和工具返回值以低信任参考续传。达到上限或工具后答复不足时，用去掉工具提示的终轮请求成稿。分组、全部笔记和不挂载范围由请求固定，并在 Room 执行时复核。单篇笔记协作沿用现有选区链路。

工具在 Room 事务里复核项目、对话与生成归属。每次发送对应一个固定的新建 ID，同一请求重试复用已有笔记。创建和动作记录一起提交。动作记录使用助手消息现有 v1 快照的可选字段，只含显示摘要和笔记键。正文保持原有的数据路径，Room 和业务备份结构沿用。实现和验证见 [工作区 Harness 任务](docs/exec-plans/T-20261119-workspace-harness.md)。

### v0.7.0 混沌捕获与编辑器派生

混沌条目与正式笔记保存在同一 Room 表，由 DAO 按归属过滤。转正保留记录 ID 并在事务内更新位置及双链。文字先落库，AppContainer 的监督协程负责媒体预览与短请求。图像与视频原件使用持久 URI 或应用私有流式副本。视频在设备上抽帧、去重并保存 JPEG 九宫格。显式业务 ZIP 保留达到容量限制内的预览与派生数据，设备 URI 不跨 ZIP。

快脑按 API 连接配置保存，连接授权后发送限定上下文或单张预览。编辑器对预测使用可取消任务和输入快照，对派生用已保存正文的 SHA-256 及数据库条件更新。原生编辑器在展示层绘制提示。见 [v0.7.0 实施](docs/exec-plans/T-20261119-delta-v070.md)。

v0.7.2 对抖音、小红书和 B 站分享使用主线程离屏 WebView 探测页面，原生媒体 API 抽取支持 Range 的视频帧或拼合图片，结果保存在现有预览路径。交互式通行证与探测共用 WebView 的本机平台 Cookie。预测在现有 Room 笔记表内查询一条同工作区历史，发送前裁剪上下文。见 [v0.7.2 实施](docs/exec-plans/T-20261120-delta-v072.md)。

### v0.8.0 分享与媒体切分

外部 `ACTION_SEND` 由 `ShareIntakeActivity` 接收，使用应用容器的混沌服务把媒体复制和 Room 提交安排在退场之前。容器向混沌服务注入 `StreamSniffer` 和 `MediaSlicer`，Android 实现负责 WebView、每个媒体源的请求头、AAC 封装和本地拼图。深度请求在连接授权后使用三协议客户端，回写采用带原内容条件的单次 UPDATE。实现与验证见 [v0.8.0 任务](docs/exec-plans/T-20261120-delta-v080.md)。

### 软字幕优先与双轨视觉提纯

混沌条目先落库，由 `DistillForegroundService` 串行处理待提纯和重试条目。B 站、小红书和抖音走 `PlatformMediaResolver` 与 `HttpRedirectClient`，可见 WebView 负责通行证登录。B 站优先读 WBI 字幕，其次读取签名的 360p MP4。小红书和抖音解析分享页的内嵌结构化数据。切片器把远端 MP4 缓存限制在 35 MiB，本地视频通过 URI 直读，生成相同的字幕带和全景图。视频须有字幕或有效帧才能请求主脑。主脑连接服从后台发送授权，高清双轨复用媒体授权。错误在现有字段登记，成稿清洗后通过 Room 条件更新保存，原始链接保存在 `derivedJson`。见 [v0.8.3 任务](docs/exec-plans/T-20261121-delta-v083.md)。
