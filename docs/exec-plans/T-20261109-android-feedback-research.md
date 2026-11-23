# T-20261109 Android 真机反馈技术研究

2026-11-09 · 完成（文档与源码研究；部分厂商接口来源受限） · 本聊天 Codex 负责，已释放写入。

根据用户「根据需求文档开始调研」，覆盖 [需求草案](T-20261109-android-feedback-intake.md) A1–A8、D1–D5。交付条件为逐项可行性、可追溯的官方与源码证据、方案取舍、未验证条件和后续验收入口。范围为只读资料与源码核对、研究报告及索引。业务源码、需求确认、版本指定、依赖、真实账号/凭据/数据、付费调用、设备安装及发布均不在本轮范围。

开工分支 `codex/chatgpt-subscription-login`，HEAD `56e10de`，暂存区为空。工作区含 v0.6.3 候选和既有文档差异，研究以当前文件为准。相关 [需求](T-20261109-android-feedback-intake.md) 和 [实施](T-20261109-v063-implementation.md) 记录已释放写入，开工索引未见重叠进行中任务。已保留索引前副本；仅添加本轮索引行。开工在项目根运行 `python3 tools/check.py quick` 通过（78 份文档、545 个本地链接、25 项资产）。下一步汇总来源与现有实现的差距，补齐限制和验证矩阵。

## 工程基线和研究口径

v0.6.3 候选为 versionCode 21，minSdk 26、targetSdk/compileSdk 35，Compose BOM 2024.12.01、Room 2.6.1 / schema 10。聊天使用现有 HttpURLConnection/SSE、Chat Completions、Claude Messages 和独立 ChatGPT 订阅 Responses 路径。现有业务 ZIP 外层 version 1，凭据在业务 ZIP 之外。截图 APK 哈希未确认，历史合成设备报告只用于定位已有覆盖。参见 [构建配置](../../android/app/build.gradle.kts)、[架构](../../ARCHITECTURE.md)、[质量矩阵](../quality.md)和 [备份 ADR](../decisions/0001-backup-excludes-api-config.md)。

下文「官方」指 2026-11-09 实际打开的公开资料，「源码」指当前工作区的静态观察，「建议」是待确认的工程推断。未进行应用运行实验；模型可用性、权限行为和交互体验均须独立验收。涉及提醒时间的比较假设按设备当地墙钟重复，涉及后台生成的比较假设由前台用户明确发送、继续同一条流。

## A1、A4、A5 · 对话提示、页面入口和目录树

| 项目 | 源码事实 | 候选与建议 | 待验证 |
| --- | --- | --- | --- |
| A1 / D1 | [ChatScreen](../../android/app/src/main/java/com/dspro/android/ui/ChatScreen.kt) 与 [ChatGptSettingsScreen](../../android/app/src/main/java/com/dspro/android/ui/ChatGptSettingsScreen.kt) 分别处理输入区提示、授权成功；[DshApp](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 的发送和重试门禁有独立分支，按目标与资料覆盖校验。 | 沿用全部确认最省改动但普通订阅消息仍多一次点击。建议分别收起视觉提示、授权成功确认及普通消息门禁。普通消息应先定义为该账号已配置、同一目标且无新增资料外发；历史快照、项目知识、记忆、显式引用及附件都要纳入「普通」判定。扩大范围、账号变化和重试仍按 D1 决定。 | 授权成功后状态刷新，失效或超额仍反馈。构造纯文本、项目有自动资料、换账号、资料变化和重生成，检查实际请求目标与 payload。 |
| A4 / D3 | [页面手势](../../android/app/src/main/java/com/dspro/android/ui/WorkspaceGestures.kt)、[目录](../../android/app/src/main/java/com/dspro/android/ui/LibraryScreen.kt)、[侧栏](../../android/app/src/main/java/com/dspro/android/ui/Sidebar.kt) 已有入口和树状态。深浅两套原图/衍生资源有独立来源记录。 | 建议复用现有导航和保存门禁，把开合绑定同一状态，移除跨页滑动手势和指定入口。比重写导航更少影响编辑与返回栈。Logo 共用布局尺寸、对齐及同一基准稿，可派生适应背景的展示资源，保留原件。目录行内新建子文件夹是否继续可用由 D3 确定。 | 两主题同屏尺寸与对比度，显式入口、返回、草稿保存失败、嵌套树，文本选择/表格/工具条横滑；分类入口移除后的历史分类读取。 |
| A5 / D3 | [笔记编辑器](../../android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt) 已有移动入口。[笔记 Repository](../../android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt) 和 [聊天 Repository](../../android/app/src/main/java/com/dspro/android/data/notes/ChatRepository.kt) 有按项目与目录校验的移动，文件夹移动检查归档和循环。 | 建议复用目录树的层级与 ID、单独保存临时预选及展开状态，确认时才走原入口的持久化或草稿流程。沿用即时选择无法提供取消；复制一份独立树模型容易与目录筛选漂移。 | 选择重名路径、根目录、已归档或失效目标、文件夹后代、取消、写入失败和新草稿。确认覆盖笔记、对话、文件夹中的哪些入口。 |

品牌原件、展示文件和历史来源见 [资产记录](../assets.md#2026-11-07-用户暗色素材)。A1/A4/A5 有现有栈内实现路径，主要成本在交互和权限边界，暂无新增依赖或迁移的理由。

## A2 · 厂商、模型、账号与授权

实际打开 [OpenClaw 厂商目录](https://docs.openclaw.ai/providers)、[Moonshot 插件文档](https://docs.openclaw.ai/providers/moonshot)、[MiMo 插件文档](https://docs.openclaw.ai/providers/xiaomi)、[官方版本页 v2026.11.2](https://github.com/openclaw/openclaw/releases/tag/v2026.11.2) 和 [官方仓库 main 的 MIT 许可](https://raw.githubusercontent.com/openclaw/openclaw/main/LICENSE)。在线插件文档是当日目录快照，未证明与版本标签逐字段一致。MIT 许可涉及仓库软件，复制适用部分须保留版权和许可通知；厂商 API 与套餐另受各自账号及使用条件约束。建议手工维护带来源和核查日期的少量内置候选，避免把 OpenClaw 运行时、工具、价格、默认参数或目录前缀带入应用。当前应用没有 OpenClaw 依赖。

| 候选 | 官方已确认、适用范围与缺口 | 工程判断 |
| --- | --- | --- |
| Moonshot Kimi API 按量 | 开放平台 API Key，国内 `https://api.moonshot.cn/v1`、国际 `https://api.moonshot.ai/v1`；可按现有 Chat Completions 方向研究。候选裸 ID `kimi-k3`、`kimi-k3.1-pro`。目录把 `kimi-k2.6` 列为对新注册账号不可用、此前账号过渡，不能照抄 A2 表设为默认。K3/K3.1 Pro 多轮需要保留完整助手消息，K3 思考不可关闭。区域模型可见性及配额需核实。 [平台快速开始](https://platform.kimi.ai/docs/get-your-api-key) · [国内外与计费对照](https://www.kimi.com/code/docs/en/) · [平台模型表](https://platform.kimi.ai/docs/models) · [思考模型](https://platform.kimi.ai/docs/guide/use-thinking-models) | 优先，需专用能力规则与多轮兼容验证。当前 [DshApp](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 已保存流式思考但历史助手轮只传正文，[编码器](../../android/app/src/main/java/com/dspro/android/data/ApiProtocol.kt) 未编码历史 `reasoning_content`。同一目标的真实完整协议数据才可回传；旧消息、切换厂商、截断历史、重试及备份恢复不能伪造缺失字段或串发其他目标思考。 |
| 小米 MiMo 按量 | 2026-10-21 的 [小米按量文档](https://mimo.mi.com/docs/en-US/price/pay-as-you-go) 确认国内/海外实时 API 各自计价，列 `mimo-v2.6-pro`、`mimo-v2.6-flash` 及 Ultraspeed，并标记 V2.5 / V2.5 Pro 已退役。OpenClaw 记录按量 Base URL `https://api.xiaomimimo.com/v1` 和 Chat Completions。[小米下线公告](https://mimo.mi.com/docs/zh-CN/updates/deprecate) 另确认 V2.6 Pro/Flash 的思考模式不支持自定义 temperature/top_p。小米 [Chat 接口](https://mimo.mi.com/docs/en-US/api/chat)、[模型能力](https://mimo.mi.com/docs/en-US/quick-start/model) 和 [服务协议](https://mimo.mi.com/docs/terms/user-agreement) 正文未完整可读。 | 优先核对 Pro/Flash 文字流。小米接口正文、精确鉴权头、SSE 终态、reasoning 回传、非思考模式的 temperature、账号目录、区域与分发适用条件仍是接入前置；OpenClaw 可供交叉核对，不能替代厂商契约。 |
| Kimi Coding 会员 | 官方支持面向编程工具的 OpenAI / Anthropic 兼容路由与单独会员 Key，国内/海外 `api.kimi.com/coding/` / `api.kimi.ai/coding/`。自有产品集成被指向 Kimi Platform，客户端身份必须真实。 [Kimi Code 文档](https://www.kimi.com/code/docs/en/) · [账号 FAQ](https://www.kimi.com/en/help/kimi-code/faq) | 延后。是否允许布谷笔记通用对话、指定地区和公开分发未获厂商确认。后续如需评估，先取得适用范围说明，再核验模型 ID、配额、协议和真实客户端身份。 |
| MiMo Token Plan | 小米明确限制套餐额度用于编程工具场景。中国、新加坡和欧洲分别用套餐 Base URL，套餐 Key 与按量独立。文档更新于 2026-10-21。 [小米套餐说明与使用范围](https://mimo.mi.com/docs/en-US/tokenplan/Token%20Plan/subscription#package-usage) | 依现行官方限制排除出通用笔记对话方案。厂商如给出覆盖该场景的明确授权再重评。连通性测试无法回答资格问题。 |
| 沿用自定义连接 / 继续扩大目录 | 现有 [API 配置](../../android/app/src/main/java/com/dspro/android/data/ApiConfig.kt) 以 provider 保存配置，[模型目录](../../android/app/src/main/java/com/dspro/android/data/ApiModelCatalog.kt) 显式请求 `/models`、限制响应并拒绝重定向。既有 [厂商专项研究](T-20261107-provider-expansion-research.md) 已记录 Z.AI、MiniMax、Gemini 等候选与来源缺口。 | 自定义路径可保留给用户已有兼容服务，无法作为每个新厂商多轮语义和区域隔离的验证。建议用独立连接身份绑定区服、Key、目录缓存、模型能力及同意记录。其他厂商待 D2 选批再逐一核验，避免目录越大维护成本越高。 |

公开资料只覆盖产品接口与计费类型。合成测试先固定地区、实际请求路径/头、目录分页/不可用回退、401/403/429、流式失败/结束、两轮及跨目标隔离。通过后另获授权，才用最小字数的合成提示分别实测每个获批地区账号的目录、首轮、多轮及计费记录，结果不外推到其他套餐。

## A3 · 图片阅读、选中与排版

- **源码事实。** [原生编辑器](../../android/app/src/main/java/com/dspro/android/ui/notes/LiveMarkdownEditor.kt) 以文本 span 绘制附件块，编辑、原文、选区和 IME 共用原文位置。[笔记编辑器](../../android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt) 另处理新草稿手写标题，[附件预览](../../android/app/src/main/java/com/dspro/android/ui/notes/NoteAttachmentPreview.kt)、[附件文件](../../android/app/src/main/java/com/dspro/android/data/notes/NoteAttachmentFiles.kt) 与 [笔记 Repository](../../android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt) 支持私有副本、稳定 ID、复制及历史引用改写。截图中标题露标记的具体来源未复现。
- **官方能力。** Android 的 `ReplacementSpan` 可测量和绘制，交互手柄需自行做命中、选中和事件协调。Compose 有多点缩放能力可用于独立查看器。资料包含当前示例，后续先按项目 BOM 核对可用签名。 [ReplacementSpan](https://developer.android.com/reference/android/text/style/ReplacementSpan) · [Compose 多点缩放](https://developer.android.com/develop/ui/compose/touch-input/pointer-input/multi-touch)
- **方案比较。** 先统一预览与编辑阅读态的图片展示，隐藏自动文件名、按解析结果排除自动标题中的图片语法；历史标题只凭字面猜测可能误伤手写标题。沿用整行块并在命中区域呈现手柄，保留现有文本宿主，成本在选区、重排和撤销。全面换富文本或改用 HTML 编辑器会重做原文映射、版本、导入及 IME，明显提高兼容成本。查看器缩放和排版宽度分别保存，前者不写正文。
- **排版持久化建议。** 用有界相对宽度保存每处图片的排版，按渲染宽度和原始比例换算。正文内可识别的扩展可随历史和复制自然流转，但须定义旧客户端和便携导出如何降级、解析器如何兼容旧引用。独立元数据则需要稳定的出现位置 ID、版本快照与 ZIP 规则，不能只用附件 ID、文件名或易漂移的字符偏移。文件级修改会影响其他引用且损害原件。建议先确认导出和历史语义，再定表示。
- **待验证。** 同图重复引用和同名不同图、旧引用、缺失图、代码块字面标记、纯图片标题、长图和 EXIF、旋转后宽度、相邻光标/中文 IME、撤销重做、复制/版本/旧 ZIP 读回。等比手柄、裁剪与文字环绕范围按 D3 决定。

## A6 · 后台生成与系统中断

**源码事实。** [DshApp](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 在界面协程内启动流，按活跃页面状态更新、间隔保存部分内容；[Manifest](../../android/app/src/main/AndroidManifest.xml) 无相应服务和通知权限，[MainActivity](../../android/app/src/main/java/com/dspro/android/MainActivity.kt) 未实现通知对应的冷/热启动路由。仅维持现有协程无法为界面销毁、任务划除及进程死亡提供验收保障。

| 方案 | 适用性与成本 |
| --- | --- |
| 应用级协程 / ViewModel | 可先从页面解耦，配置变化较易处理。纯进程内任务的生存期仍受系统调度，无法提供持久后台承诺。 |
| 直接前台服务（FGS） | 建议优先验证。由用户点击发送时启动，服务持有现有单条流。Android 14+/target 34+ 要声明类型及相应权限，`dataSync` 的取数/传输是候选类型，实际适用和发布审核需核查。Android 15/target 35 下，后台同类型合计约 6 小时/24 小时并有超时回调。Android 13+ 拒绝通知时仍可启动 FGS 并须提供其运行通知，系统任务管理器仍可见，普通完成通知可能无法展示。 [服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types) · [时限](https://developer.android.com/develop/background-work/services/fgs/timeout) · [通知权限](https://developer.android.com/develop/ui/compose/notifications/notification-permission) |
| WorkManager / 远端任务 | 长运行 Worker 本身使用 FGS，Android 16 起还可能耗尽 job quota，当前项目未引入。适合可重试任务的调度语义不自动适用计费推理。远端恢复方案需要已确认的厂商任务标识和幂等查询能力，或引入后端和凭据/数据保管，当前架构与授权均未覆盖。 [长运行 Worker](https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running) |

**建议。** 固定请求的会话、消息、目标、账号和上下文快照，UI 观察同一会话状态。以尝试 ID 绑定持久化增量及终态，先确认写入成功再发布单条完成通知，通知只携带定位 ID，锁屏默认避免暴露回复正文。中断时保留已存片段，下次启动辨识没有活动任务的生成记录；默认由用户明确重试。服务启动失败、断网、主动取消、超时、项目/会话删除、备份替换和连接清除都要有确定的状态和提交边界。运行期账号令牌继续留在既有安全存储或内存路径。

**官方限制与验证。** Home/切应用/锁屏是优先可行档；最近任务划除有独立的 `onTaskRemoved` / `stopWithTask` 语义，仍要验证 OEM 行为。Android 13+ 的系统任务管理器 Stop 结束整进程且不回调应用，设置中的强行停止也单列，连续生成无法保证。以 Android 15/17 专用合成 AVD 的慢 SSE 验证上述路径、冷/热通知路由、权限拒绝、单次落库和无静默重发；获准后再做用户设备的锁屏/电池策略验证。 [Service API](https://developer.android.com/reference/android/app/Service#onTaskRemoved(android.content.Intent)) · [系统主动停止](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping)

## A7 · 笔记闹钟

**官方事实。** Android 的重复闹钟从 API 19 起为非精确；要按周几及墙钟分钟触发，可用一次性闹钟、每次计算下一次。Android 12+ 精确排期需核对特殊权限，Android 14+ 多数目标 33+ 新装默认不授予 `SCHEDULE_EXACT_ALARM`，跨设备恢复也可能没有。通知权限/渠道与排期能力独立。全屏通知在 Android 14+ 有单独限制，若走 Google Play，自动授予场景集中于以闹钟或通话为核心的应用。 [AlarmManager 指南](https://developer.android.com/develop/background-work/services/alarms) · [Android 14 默认授权](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms) · [Play 前台服务和全屏意图](https://support.google.com/googleplay/android-developer/answer/13392821)

**候选与建议。** 若 D4 接受误差，非精确 AlarmManager + 通知能覆盖后台提醒，Doze 会进一步影响时间；若要求准点，建议先评估 `SCHEDULE_EXACT_ALARM` + 单次 `setExactAndAllowWhileIdle` + 通知，明确权限拒绝后是显示未排期还是经用户选择采用近似提醒。系统时钟委托难以维持本应用的内容、笔记跳转和编辑/删除同步；全屏响铃还需确认授权、渠道、声音/勿扰以及发行限制。首轮研究建议以通知为提醒入口，响铃取舍由 D4 确认。

**数据与验证。** 将规则与系统排期分开，按稳定提醒 ID/排期版本取消与重排，触发时重读启用状态与归属，避免删除或恢复后的旧广播。规则包含当地时间、星期集合、内容、启用状态、笔记 ID；闹钟本身在重启后需要重建。待决定重启、时区/DST（不存在或重复的时刻）、单次、归档/回收站及业务 ZIP 恢复语义。通知跳转使用笔记 ID，锁屏内容需产品确认。后续合成 AVD 验证权限组合、休眠、改时区、周一/周三排期、重复触发去重、编辑旧闹钟取消、停用、重启和恢复后的无幽灵提醒。闹钟原型、权限申请和设备验证未执行。

## A8 · 对话级设置

- **源码事实。** [RequestContext](../../android/app/src/main/java/com/dspro/android/data/RequestContext.kt) 将项目指令与记忆加入 system，引用资料通过 [快照服务](../../android/app/src/main/java/com/dspro/android/data/notes/ContextSnapshotService.kt) 固定。[ApiProtocol](../../android/app/src/main/java/com/dspro/android/data/ApiProtocol.kt) 依协议映射 system 和资料角色，[订阅编码](../../android/app/src/main/java/com/dspro/android/data/chatgpt/ChatGptProtocol.kt) 当前不发送 temperature，账号目录的思考档位也不证明采样参数支持。现有 DeepSeek 搜索另有独立上下文拼装分支，实施时须一并检查角色。
- **候选与建议。** 全局偏好简单，但不满足两会话独立。按会话 ID 的本机偏好可避免立即迁移，但复制/删除/恢复后有失配风险；若设置属于对话长期数据，优先研究 Room 的可空字段或关联记录、旧备份默认值和恢复策略。旧会话维持当前默认组装。会话层配置需要在发送时固定，重生成用原配置还是当前配置须明示，资料以低权限参考角色进入请求。D5 先定历史开关与资料查看/管理、项目与会话提示词优先级、记忆是否独立于历史开关；最近 N 轮、逐条排除及预算另有跨模型分词和角色完整性成本。
- **能力与验证。** temperature 仅对已核实的「连接、模型、协议、思考模式」组合展示并编码，按官方范围校验，默认/未知省略。OpenClaw 的 K3 适配会移除采样覆盖，可作为该路由的实现证据，不能外推到所有厂商模型。MiMo V2.6 Pro/Flash 思考模式应省略 temperature。现有订阅路径维持默认，直到有该订阅接口的型号证据。后续用两会话及旧备份验证隔离，构造历史关、当前引用仍带入、无资料串项目、目标或配置变化、快照重试和不支持参数省略；支持模型参数的线上生效另核实。 [OpenClaw Moonshot 协议行为](https://docs.openclaw.ai/providers/moonshot)

## 待决定与下一步

| 待决定 | 可先推进的工作包与前置 |
| --- | --- |
| D1 | 先确认纯文本、自动项目资料和重试的边界，再将 A1 作为独立小改动。 |
| D2 | 决定首批是否只纳入 Moonshot 与 MiMo 按量、各自优先区域。Moonshot 先补多轮协议测试，MiMo 先取得可读完整接口并核对按量账号。 |
| D3 | 先确认 Logo 基准稿、目录子文件夹入口和移动覆盖。A4/A5 可与 A3 拆分，A3 在尺寸存储选择前先定版本/导出语义。 |
| D4 | Home/锁屏与划除分别验收，系统主动停止按中断。确认提醒精度、通知/响铃、重启和单次语义。A6、A7 分开设计和验收。 |
| D5 | 确认项目/会话指令优先级、上下文开关粒度、重生成口径及设置随备份的预期，再落实 A8 的迁移与协议验收。 |

实施授权到位后，优先用现有质量矩阵选择 `editor018`、`lifecycle019`、`network021`、迁移与 ZIP 回归，在最终同源隔离 APK 上跑合成 AVD；设备行为与真实账号验证另记录。详见 [质量说明](../quality.md#按变更选择检查)。

## 验证与交接

- 2026-11-09 在 `/Users/cris/Documents/bugu-notes`、`codex/chatgpt-subscription-login` / `56e10de` 执行 `python3 tools/check.py quick`，最终通过（79 份文档、582 个本地链接、25 项资产）。`git diff --check`、`git diff --cached --check` 及新增报告空白检查通过。链接检查覆盖本地引用，外部证据与受阻页面见各节。
- 索引相对前副本只增加一行，起止暂存区均为空，工作区原有差异保留。本轮实际变更为本报告及 [任务索引](README.md)。未启动应用、构建、运行回归或使用在线推理，未读取真实账号、凭据与业务数据。
- 下一步按上表确认 D1–D5 和独立工作包。MiMo 先恢复官方协议与条款可读性；Android 权限、任务寿命及真实触屏行为保留到获准的隔离验证。本聊天已释放两处写入，检查进程退出，无本轮构建或服务进程。
- 回退仅删除本报告和本轮新增的索引行，保留其余既有及后续差异。索引前副本和起始 Git 状态存于 `/tmp/bugu-research-1109.VDuz62/`，关键证据以本报告为准。

## 第二阶段 · 接入与兼容性复核

2026-11-09 · 完成（文档和源码核对；应用授权待确认） · 本聊天 Codex；用户要求「开始第二步调研」。本轮将第二步按首轮技术缺口推进，优先 MiMo 协议与授权边界，并细化 A3、A6–A8 的验证入口。仅写入原研究报告与索引行。以当前 v0.6.3 工作区 / `56e10de` 为基线，暂存区为空，前序任务已释放写入，开工 quick 通过（79 份文档、582 个本地链接、25 项资产）。已保留两份前副本，保留既有差异。

### MiMo 按量接入：协议已查到，应用授权待确认

以下为 2026-11-09 复核的一手证据，补齐首轮「来源受限」的记录。通过公开文档和浏览器渲染读取页面正文，无账号或推理请求。

| 范围 | 官方事实 | 对 v0.6.3 的影响 |
| --- | --- | --- |
| 账号、鉴权和地址 | 小米个人账号在开放平台创建按量 Key。实时文本接口 `POST https://api.xiaomimimo.com/v1/chat/completions` 可使用 Bearer 或 `api-key`；套餐与批量各有独立地址和凭据。 [首次调用](https://mimo.mi.com/docs/zh-CN/quick-start/summary/first-api-call) · [鉴权 FAQ](https://mimo.mi.com/docs/en-US/quick-start/faq/api-integration) · [接口正文，2026-10-20](https://mimo.mi.com/docs/zh-CN/api/chat/openai-api) | [现有 HTTP 客户端](../../android/app/src/main/java/com/dspro/android/data/DeepSeekClient.kt) 的 Bearer、禁止重定向及 SSE 帧读取可作为复用候选。独立按量连接绑定官方主机和 Key，拒绝个人与团队套餐凭据用于按量路由。 |
| 模型目录 | `GET /v1/models` 返回 `data[].id` 等字段，示例混有 ASR、TTS 和文本。文档未声明该结果能证明逐模型能力或账号配额，也未给出分页契约。 [列出模型，2026-07-17](https://mimo.mi.com/docs/zh-CN/api/model/list-models-get) | [现有目录入口](../../android/app/src/main/java/com/dspro/android/data/ApiModelCatalog.kt) 有明确厂商白名单，MiMo 需单独纳入。建议先按 Pro/Flash 文本能力表与实际目录取交集。刷新失败可保留上次结果和状态，空目录/型号不可用要与鉴权错误分开。 |
| 思考和采样 | V2.6 Pro/Flash 默认启用思考，`thinking.type` 支持开关。接口声明通用 temperature 范围 0–1.5，思考模式固定采样值。思考模式的多轮工具调用历史要求完整回传相关 `reasoning_content`，缺失可返回 400；普通文本多轮未发现同等硬性条件。 [接口正文](https://mimo.mi.com/docs/zh-CN/api/chat/openai-api) · [深度思考](https://mimo.mi.com/docs/en-US/quick-start/usage-guide/text-generation/deep-thinking) | 建议首批只做文本，默认参数由厂商决定，思考模式省略 temperature。非思考模式待按 Pro/Flash 逐一确认参数可生效。普通多轮实测与 Kimi 分开，后续若引入工具需单独设计历史协议保存。 |
| SSE 正常与异常终态 | 深度思考指南示例有 `delta.reasoning_content`、正文、可空 `delta.tool_calls`、末尾用量帧（空 `choices`）和 `[DONE]`。接口列 `stop`、`length`、`tool_calls`、`content_filter`、`repetition_truncation`。 [深度思考 SSE 示例](https://mimo.mi.com/docs/en-US/quick-start/usage-guide/text-generation/deep-thinking) · [终态字段](https://mimo.mi.com/docs/zh-CN/api/chat/openai-api) | **静态核对发现正常流接入阻塞。** [ChatStreamDecoder](../../android/app/src/main/java/com/dspro/android/data/ApiProtocol.kt) 用字段存在判断工具调用，官方示例里的 `tool_calls:null` 也会触发失败。需先用合成帧复现，再让 MiMo 适配接受协议允许的空值并继续拒绝真实工具调用。保留 `stop + [DONE]` 作为成功条件，截断、过滤、流中报错和提前 EOF 保留部分结果并明确状态。 |

**中国区服务协议。** 浏览器读取了 2026-07-07 生效的中国区正文。第 1.1 节明示开放平台 API 服务，并区分境外适用条款。第 2.3 节限制账号共享和 Key 泄露，并要求勿在浏览器或其他客户端代码中暴露 Key。第 3.2.8–3.2.9 节限制未经小米授权的第三方工具接入、使用与分发。第 4 节覆盖中国大陆个人信息处理，第 5.3 节涉及品牌标识使用。公开的 API 文档提供接入契约，但这些材料未明确确认布谷笔记原生客户端由用户自带 Key 并公开分发的适用条件。协议限制是事实，具体适用性是待厂商书面澄清的问题。 [中国区服务协议](https://mimo.mi.com/docs/quick-start/terms/user-agreement)

**取舍。** 建议技术上保留 MiMo 按量候选，公开内置预设与真实账号试验先以获得适用说明为前置。确认项是用户自带 Key 的原生客户端、公开分发、Key 仅用户本地加密且不进入源码或 APK、允许地区和品牌标识。境外协议本轮未确认，先不把中国区条款外推。既有自定义连接按原规则使用，不能作为绕开厂商限制的路径。取得书面口径后，先用纯合成 `network021` fixture 覆盖官方样例、拒绝重定向、非推理目录和套餐隔离，再另获授权，用短合成文本核对计费、错误码和两轮流式。由同一账号实际目录和限额决定可见性，官方目录示例不构成上线资格。

### 后台生成与提醒：分离任务所有权和系统排期

- **源码事实。** [DshApp](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 的 `saveActive()` 捕获当前会话并异步写入。现有 [ChatRepository.saveSession](../../android/app/src/main/java/com/dspro/android/data/notes/ChatRepository.kt) 在事务内清除并重写整组消息。若把原保存方式直接同时交给服务和 UI，旧快照可能覆盖较新的生成终态。另一个边界是 [备份恢复](../../android/app/src/main/java/com/dspro/android/data/notes/BackupService.kt) 会替换业务表，恢复后会话 ID 可能重新出现。
- **工程建议。** A6 首版保留同一时间一条生成。发送先持久化目标会话和助手占位，服务按会话/消息/尝试标识写入自身占位，增量、取消与终态使用同一写入所有权。恢复先阻止新发送并等待停止或终态写入，成功替换后旧回调不能写入新数据。进程重建只处理遗留状态，无自动重新 POST。提交成功才发送完成通知，通知 ID 稳定去重。若进程死在提交和通知之间，建议以已保存对话为准，并单独确认是否需要补发通知，避免为了补通知重启推理。
- **Android 分档。** 任务管理器 Stop 杀进程、无回调，Android 官方明确已排任务与闹钟仍会触发。设置「强行停止」进入 stopped state，在 Android 15 会取消 PendingIntent，用户再次打开应用等解除后才可重建。最近任务划除、配置变化、锁屏及省电策略各自验证。两类停止的验收分开，A6 的推理中断与 A7 的排期恢复也分开。 [任务管理器 Stop，2026-10-28 更新](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping) · [Android 15 stopped state](https://developer.android.com/about/versions/15/behavior-changes-all#stopped-state)
- **排期身份与兼容。** `PendingIntent` 匹配不依赖 extras，提醒 ID 应进入明确的 Intent identity，排期版本由触发时的持久化状态核对。优先选择同一提醒下一次单次触发；应用重启、时区变化、精确权限重新授予时对账。若提醒规则随业务 ZIP 恢复，只恢复规则，系统排期以当前设备权限重新生成，旧排期用身份和版本隔离。若提醒只留本机，同样要定义备份替换后已绑定笔记的处理，避免 ID 被重用。 [PendingIntent](https://developer.android.com/reference/android/app/PendingIntent) · [AlarmManager 指南](https://developer.android.com/develop/background-work/services/alarms)
- **隔离验证顺序。** 合成慢 SSE 计数请求，用 Home/锁屏/旋转/返回原对话验证单次发送与落库；竞态中插入切会话、取消、删除及替换备份，断言旧流不会复活。再验证最近任务划除、系统任务管理器 Stop（Android 文档给出 `cmd activity stop-app`）和设置强停（分别核对生成状态与闹钟）。A7 使用独立合成笔记，测精确授权和通知四种组合、重启重排、取消后迟到广播、重复日期与时区变化。上述为待执行的设备用例。

### 图片尺寸、对话设置和旧备份

| 决策 | 最小候选与验收条件 |
| --- | --- |
| A3 尺寸随版本恢复 | [正文文档](../../android/app/src/main/java/com/dspro/android/ui/notes/ContinuousNoteEditor.kt) 的撤销按正文快照工作，版本记录也保存正文。若 D3 接受便携导出只保留图片和相对链接，优先验证正文内逐次出现的尺寸扩展，导出时按解析节点剥离扩展并沿用 [相对路径改写](../../android/app/src/main/java/com/dspro/android/data/notes/NoteAttachmentFiles.kt)。CommonMark 0.31.2 的图片节点没有通用宽度属性，不能假定旧应用或其他阅读器能解释扩展。若必须让旧客户端或外部 Markdown 读取原样，则比较独立元数据，版本、复制、业务 ZIP 和撤销须同步带上位置身份与尺寸。 [CommonMark 图片规范](https://spec.commonmark.org/0.31.2/#images) |
| A3 交互和原件保护 | 拖动中的宽度暂存在交互层，松手作为一次可撤销变更；取消不落盘。对同一附件的两处引用只调整其中一处。覆盖纯图标题、代码块字面标记、格式化后选区映射、中文组合输入、撤销/重做、复制后独立调整、版本恢复、旧 ZIP 导入与导出图片可读，原文件哈希需一致。扩展具体语法留待旧 v0.6.3 解析与导出验证后决定。 |
| A7/A8 结构化数据 | 当前 [业务 ZIP](../../android/app/src/main/java/com/dspro/android/data/notes/BackupService.kt) 读取 databaseVersion 6 至当前 schema 10，并在恢复时按表写入。若纳入新规则或逐对话设置，迁移与 ZIP 读写必须一起设计，旧备份补默认且新备份给旧客户端的兼容性单列。验收需覆盖 schema 10 升级、旧 ZIP 缺字段、较新备份被旧版本明确拒绝、恢复失败回滚及成功后排期/运行任务重新对账。Key 和正在运行的网络任务始终与业务 ZIP 分离。 |
| A8 外发范围和重试 | 现有 [上下文组装](../../android/app/src/main/java/com/dspro/android/data/RequestContext.kt) 与 [发送确认](../../android/app/src/main/java/com/dspro/android/data/SendConsent.kt) 应作为共用核对点。先拟定历史开关、当前引用、项目知识及记忆四项的请求矩阵，明确关闭历史不删除记录。再决定重试复用原快照或按当前设置发起，后一种需重新判定资料与目标授权。同步验证会话设置恢复的默认行为、厂商思考开关与 temperature 能力分离。 |

### 二阶段交接

可独立推进的实施边界仍由 D1–D5 决定。此轮新增的阻塞是 MiMo 的空工具字段适配和第三方原生分发口径。其余工作可按导航/发送提示、图片兼容、后台生成、闹钟与对话设置分别定验收。二阶段只补资料和静态走查，未执行应用、原型、构建、回归、账号登录或付费测试。

起止 HEAD 均为 `56e10de`，暂存区为空。在项目根执行 `python3 tools/check.py quick`、`git diff --check`、`git diff --cached --check` 和报告空白核对通过。索引只更新本研究行，保留原报告正文和既有工作区差异。回退可移除二阶段追加内容并恢复该索引行，前副本位于 `/tmp/bugu-research-stage2.z1m3ad/`。本聊天已释放写入，无本轮构建或服务进程。
