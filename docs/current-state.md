# 当前工程状态与审计基线

日期：2026-11-06。静态审计见 [R00](exec-plans/R00-reboot-audit.md)，本次获准实施的资产/版本保护见 [R01](exec-plans/R01-version-protection.md)，实际隔离验证见 [R02](exec-plans/R02-quality-baseline.md)。本文件区分审计、历史记录与本次执行证据，不依赖其他会话的聊天。

## 已确认状态

| 项目 | 当前证据 |
| --- | --- |
| 版本 | [app/build.gradle.kts](../android/app/build.gradle.kts)：0.9.5 / versionCode 38（Android 调试候选，公开 main 仍为 0.4.0 / 15），applicationId `com.dspro.android`；验收见 [v0.9.5 增量交付](exec-plans/T-20261122-delta-v095.md) |
| 工具链 | [根构建](../android/build.gradle.kts)：AGP 8.7.3、Kotlin/Compose 插件 2.0.21、KSP 2.0.21-1.0.28；[Wrapper](../android/gradle/wrapper/gradle-wrapper.properties)：Gradle 8.9 |
| SDK / JVM | minSdk 26、compileSdk/targetSdk 35、Build Tools 35.0.1；源码及字节码目标 17，既有构建文档使用 JDK 21 |
| 存储 | [NotesDatabase](../android/app/src/main/java/com/dspro/android/data/notes/NotesDatabase.kt)：Room 2.6.1、schema 15、14 个实体，迁移 1→15。14→15 为笔记和黑洞新增统一软删除标记，并从既有删除时间回填。[Room 导出](../android/app/schemas/com.dspro.android.data.notes.NotesDatabase/15.json) |
| UI / 网络 | Compose、Material 3、Flow；HttpURLConnection 和手工 SSE；v0.3.0 的 Claude 协议与安全配置为离线候选，设备及在线验收待完成；v0.4.0 目录树与内容归属代码已实现并通过离线构建/Lint，视觉设备验收待完成，详见 [实施任务](exec-plans/T-20261107-v040-implementation.md) |
| 依赖来源 | [settings.gradle.kts](../android/settings.gradle.kts) 配置阿里云镜像及官方仓库；检查范围内未发现依赖锁定或校验元数据 |
| Web | [prototype](../prototype/README.md)：独立无依赖交互演示，localStorage 与模拟输出；未发现 Node 包管理清单 |
| Git | 本次已新建本地仓库 main，初始保护提交 8ea1938；根 .gitignore 排除本机/敏感/生成文件；2026-11-07 获用户明确授权后已公开至 GitHub `maho37523/bugu-notes`，origin 已建立、main 已推送、MIT 已识别；原历史来源仍未确认，见 R01 及 GitHub 上传任务 |
| CI / 静态检查 | 已有 Android Lint、六项回归与新增 tools/check.py 本地入口；未引入 CI、Detekt 或 ktlint，见 [quality](quality.md) |

## 目录与文档口径

`android/` 是原生实现和历史 APK；`prototype/` 是演示；`tools/regression/` 与 `android/tools/regression/` 是回归资产；`docs/` 保存产品、历史版本及新工程文档。具体资源见 [assets](assets.md)。

[根 README](../README.md) 与 [Android README](../android/README.md) 的历史正文停留在 v0.2.0；[旧功能审计](05-feature-audit-and-roadmap.md) 明确描述 v0.1.1，不能据其认定当前没有项目或聊天持久化。[原架构文档](04-notes-architecture.md) 和 [原型技术方案](03-prototype-tech-plan.md) 按历史背景阅读，不覆盖当前代码事实。当前导航与状态以本套文档为准，发布事实仍引用各版本记录，不重写历史。

## 验证证据及其限制

- [v0.2.1 发布记录](15-bugu-notes-v0.2.1-release.md) 报告构建、Lint 与多项回归通过。这是历史记录，不是本阶段重新运行结果。
- R00 只读核对 `android/Bugu-Notes-v0.2.1-debug.apk` SHA-256 为 `01e23b033018ca9b8bb9a5fbfb1a12b06cb3564128651318a6b54ba1ca14676f`，与发布记录相符；源码和历史安装包是否严格对应仍未确认。
- 现存 `android/app/build/reports/lint-results-debug.txt` 记录 0 errors / 12 warnings，但包含旧目录 `DS-Pro-4-Android` 路径，不能证明当前目录可重现构建。
- 既有 [M01](exec-plans/M01-design-assets.md) 通过记录仍是历史证据，临时产物不是长期基线。
- R01 归档并隔离恢复核对 169 项内容和权限，建立本地 Git；原件保留，未读取真实凭据、本机配置内容或私钥。保护归档只在本机，不是异地或用户数据备份。
- R02 在全新隔离副本实际构建/Lint通过；原始六回归中五项通过，历史 v6 测试夹具复现 schema 8 重复列错误，最小修复后通过。最终统一入口另建全新副本：构建 44.88 秒、48 任务、0 errors / 4 warnings，六项回归及工具 10 项自检全部通过，精确证据见 R02/R04。
- v0.4.0 在新隔离副本通过 schema 8→9 Room 迁移、schema 8/7/6 备份转换、scope/目录树 Repository 回归及原有五类回归；最新完整报告见 [实施任务](exec-plans/T-20261107-v040-implementation.md)。这只覆盖合成 JDBC/ZIP 输入和离线构建，不是 Android 设备或真实历史数据验收。
- 25 项设计哈希通过。新增 [R03 离线恢复失败回归](exec-plans/R03-data-safety.md) 已定向通过，数据库/旧附件保持、暂存文件清理有合成测试证据；不代表真实设备、真实历史库或完整迁移验证。
- 工程基础阶段未安装或启动应用。2026-11-07 [启动故障任务](exec-plans/T-20261107-v040-startup-crash.md) 后续通过 USB 日志定位旧临时草稿悬空 folderId 导致迁移闪退；SQL 升级读取仅将该失效引用归 null，保留草稿与附件，ZIP/v9 严格验证不变。原包合成复现失败、修复后 Android 15/17 同类升级及完整 baseline 通过；获用户明确批准、私有备份并校验后，在 OPPO Android 17 覆盖安装修复包并确认启动存活、首页前台、无新增崩溃。真实内容逐条一致性由用户验收；未做在线 API、中文 IME 或全部历史链验证。

## 工程体系落地程度

[AGENTS](../AGENTS.md)、[会话规则](workflow.md)、[任务索引](exec-plans/README.md) 和 [重启计划](exec-plans/000-project-reboot.md) 定义开工/验收/交接；本地版本保护与 [检查入口](../tools/check.py) 已建立且集成验证通过，见 [R04](exec-plans/R04-check-automation.md)。工程基础阶段已完成；用户已另行开启 v0.3.0 业务开发，实际进度见实施任务。CI、异地备份、完整历史升级和设备验收尚未建立，不声称完整长期可靠性已验证。

## 风险与未知事项

| 风险 | 证据 / 限制 |
| --- | --- |
| 启动清理数据 | [DsApplication](../android/app/src/main/java/com/dspro/android/DsApplication.kt) 清理超过 30 天的笔记回收站 |
| 恢复替换数据 | [BackupService](../android/app/src/main/java/com/dspro/android/data/notes/BackupService.kt) 替换业务表，提交后清理旧附件 |
| 凭据与系统备份 | v0.3.0 代码中加密失败停止凭据读取及请求，并为凭据偏好配置系统备份排除；Keystore 故障及备份/设备迁移的真机行为仍未确认，既有明文回退文件不会自动删除 |
| 关系与删除 | [实体](../android/app/src/main/java/com/dspro/android/data/notes/NotesEntities.kt) 未声明外键；笔记永久删除多步操作未统一事务，附件清理一致性待验证 |
| 双链范围 | [NotesDao](../android/app/src/main/java/com/dspro/android/data/notes/NotesDao.kt) 按源笔记项目和目标标题解析双链及反链；同名、旧索引、跨项目移动和目标删除有合成回归。证据见 [交互改造任务](exec-plans/T-20261114-android-interaction-overhaul.md#11-月-16-日备份和双链修复) |
| 测试复现 | 本机隔离构建已复现，入口依赖 JDK/SDK/离线缓存；完整 1→8、真实历史库、进程死亡、IME、磁盘耗尽及设备性能未确认 |
| TLS 警告 | 历史 Lint 中有依赖 BouncyCastle 的 TrustAllX509TrustManager 警告；运行时可达性未确认，不能据此认定应用关闭 TLS 校验 |

真实用户数据位置与规模、原 Git 来源、正式签名与发布渠道、字体以外视觉资产的授权来源、线上模型兼容性仍未确认。Codex 负责技术查证与隔离验证；用户只需补充无法从工程确认的来源信息、授权范围和产品取舍。未读取真实凭据或本机配置内容。

## v0.5.0 开发分支补充

用户确认 MIT 并授权先公开 v0.4.0、再开发订阅登录。公开 main 基准 `71d1afe`；`codex/chatgpt-subscription-login` 新增系统浏览器/loopback/PKCE、RS256 身份验证、独立加密账号存储、串行刷新/退出和 Responses 路由，账号目录提供模型。最终固定输入完整构建/Lint、全部离线回归与 Android15/17 的启动、升级、本地回调/平台验签/加密存储测试通过；获准后已私有备份并覆盖安装真机；用户完成0.5.0登录并报告模型可用。随后0.5.1同功能迭代备份/安装及前台启动通过，进程存活、无新增崩溃、APK 哈希一致。真实 ChatGPT 账号、地区/workspace 资格和在线推理仍未验证。与现有 API Key/其他厂商隔离，不改 schema、迁移或业务备份格式；具体进度以 [实施任务](exec-plans/T-20261107-chatgpt-login-implementation.md) 为准。

0.5.1 候选统一聊天框的已配置连接、模型与思考强度选择，按官方/目录能力映射实际参数并分别保存，隐藏聊天框邮箱；本机回调页面解释127.0.0.1及返回应用。用户已报告0.5.0真实登录可用，新候选实际结果见 [聊天选择任务](exec-plans/T-20261107-chat-controls.md)。

## v0.6.0-dev 创作工作区候选

用户本轮十三项产品需求及追答开启 [创作与资料生命周期任务](exec-plans/T-20261107-creation-workspace.md)，并另行批准 [知识库兼容方案](exec-plans/T-20261107-knowledge-compatibility.md)。首页/资源树、默认位置、编辑自动规则、笔记复制附件、版本分栏、发送确认、记忆可见性、知识库快照与暗色素材均在开发候选中；不把源码存在当成全部体验验收。前置分支起点56e10de，未提交/推送/发布或安装真机。数据库9→10只加两列，业务ZIP外层仍version1，新增databaseVersion10且继续读取6—9；旧版不能读取10备份，不能靠降级APK回退数据库。原25项资产、应用身份与历史迁移保留。

本轮已有隔离完整基线通过记录及Android15合成8→10升级/冷启动证据；最终输入与剩余验收以任务的最终报告为准。Markdown精确范围与限制见 [支持清单](markdown-support.md)，新增厂商仅为 [候选研究](exec-plans/T-20261107-provider-expansion-research.md)，没有新增厂商支持承诺。未读取真实笔记、记忆、密钥或Codex凭据。

0.6.0-dev最终完整离线基线与Android15合成AVD升级/界面/文件测试均通过：`.engineering/reports/20261107-214724-339562/summary.json`、`creation-v060-delivery-startup35/`、`creation-v060-delivery-ui35/`、`creation-v060-delivery-files35/`。APK哈希和范围见创作任务。没有真机安装、真实账号/资料或在线测试；源文件未提交/推送，本聊天已释放写入。

2026-11-07 目录与操作精简：用户另确认资料库直接采用目录树、删除独立目录入口，并授权按体验审查建议实施。源码已直接展示混合树，简化创作导航/编辑工具/设置分组，知识库选项显示路径。仍为0.6.0-dev候选，未真机或在线验收；本轮证据与交接见[精简任务](exec-plans/T-20261107-ui-simplification.md)。

## v0.6.1 创作体验候选

2026-11-08 用户开启实时渲染及导航体验实施，当前构建版本0.6.1 / 19；完整同源离线基线通过。新增正文内段落实时排版、源码编辑、侧栏创作入口和布局调整；设备模拟器在应用安装前启动失败，实际视觉/触屏验收受阻，不能视为正式交付或完整体验通过。此前0.6.0-dev记录保留为历史；范围、失败证据与交接见 [v0.6.1任务](exec-plans/T-20261108-v061-implementation.md)。

## v0.6.2 移动端精简交付

2026-11-08 用户开启实施并确认 D1—D4，另同意用独立偏好保存草稿固定时间名。单一原生全文输入内嵌 Compose，保留 NoteDocument、原文和全局选区。标签、附件和工具精简，主页面与目录双入口及双向滑动，对话界面精简并调整气泡留白，工作区搜索新增带完整路径的文件夹结果。2026-11-09 构建调试 APK，离线基线及 Android 15、17 合成升级和原生输入通过。schema 10、迁移、业务 ZIP 及 API/订阅路径不变。包路径、设备覆盖和待体验验收项见 [v0.6.2 实施任务](exec-plans/T-20261108-v062-implementation.md)。

## v0.6.3 编辑器实施

2026-11-09 用户开启开发。范围为手动版本历史、常驻横滑格式工具、附件插入与块布局。离线基线和 Android 15 / 17 同哈希合成设备验证通过，调试 APK 已生成。报告和待验收项见 [v0.6.3 实施任务](exec-plans/T-20261109-v063-implementation.md)。


## Android 真机反馈首批候选

2026-11-09 用户开启 [Android 真机反馈开发方案](exec-plans/T-20261109-android-feedback-plan.md) 的首批工作。P1–P3 涵盖订阅提示与发送确认、主页面和目录、确认式移动及图片排版。构建版本沿用 0.6.3 / 21，候选目标版本待定；Room schema 10 和业务 ZIP 格式沿用。实际验证、调试包及待体验项见 [实施任务](exec-plans/T-20261109-android-feedback-implementation.md)。


## Android 真机反馈整合候选

2026-11-09 用户要求完成 P4–P7 后统一交付。候选合入此前 P1–P3、Kimi 中国站按量、对话设置、后台生成和笔记闹钟。Room 当前为 schema 11，业务 ZIP 外层 version 1，可读取 databaseVersion 6–11。目标版本仍待定，调试 APK 沿用 0.6.3 / 21。完整验证和外部前置见 [P4–P7 实施任务](exec-plans/T-20261109-android-feedback-p4-p7.md)。

## 2026-11-18 质量整改实施中

用户已按 [全量计划](exec-plans/T-20261116-quality-closure-execution-plan.md) 开启实施。候选加入 W1/W2 的附件容量、归属和草稿写入保护，以及 W3—W6 的对象身份与来源返回、笔记进入讨论、本次资料预览、回答归档、目录新建和未发送草稿保留。W7 导出当前 Room schema，补生产迁移链的合成起点及构建环境参数；W8 已补测两种真实通知、版本历史写入失败和部分显示及负载条件。版本、schema 与 ZIP 外层版本不变。最新本机调试候选、合成回归和未覆盖情况见 [实施记录](exec-plans/T-20261116-quality-closure-implementation.md)。全量矩阵、独立环境与远端 CI、真实输入辅助能力、供应商在线及真人任务尚未验收。

## 2026-11-19 Android 编辑器内嵌 AI 协作

候选将笔记讨论入口调整为编辑器内抽屉，支持原始 Markdown 选区或全文快照、回复写入与四秒撤销。独立对话的「存为新笔记」直接打开创建结果。现有 Room 11、请求协议与构建版本沿用。实现与实际验证见 [AI 协作任务](exec-plans/T-20261119-editor-collaboration.md)。

## 2026-11-19 Android 页面身份与纸张优先第一阶段

候选显式拆分笔记与独立对话路由，优先恢复内容来源。目录集中展示项目、筛选和树形列表，新建按钮浮于右下。笔记工具按需展开，独立对话将模型移到顶栏、引用收进输入容器。近次笔记以项目范围保存在现有工作区偏好中。范围及实际验证见 [第一阶段任务](exec-plans/T-20261119-paper-first.md)。

## 2026-11-19 素笺 Android

Android 的显示品牌更新为「素笺」，沿用应用包名和既有数据。默认冷启动进入目录，用户也可选择编辑或对话。外观设置增加霞鹜文楷、出版宋体和现代无衬线。独立对话使用纸面排版，模型菜单移至输入舱，点选立即生效。编辑器支持主动收起键盘和插入 Markdown 指南示例。详情见 [实施记录](exec-plans/T-20261119-sujian-android.md)。

## 2026-11-28 笔记模块命名与媒体转写策略

- **笔记｜黑洞**：目录顶栏分段控件的用户可见文案恢复为「笔记」与「黑洞」。`f57b81ead0b36`（Phase 04A）曾将「笔记」改成「案头」并同步改写 `tools/regression/chaos_v070.py` 契约，同时从 `tools/check.py` 的 `LEGACY_UI_TERMS` 移除「案头」，导致后续迭代缺少回流拦截。本轮已复原 UI、androidTest/runtime 工具契约，并把「案头」重新纳入退役用语门禁；`AGENTS.md` 要求未经产品决策不得再改功能名称。
- **转写媒体获取**：抖音远程抽轨已证明不划算，生产**不**自动尝试；见 [探测记录](exec-plans/T-20261128-douyin-remote-audio-probe.md)。默认整段 MP4 下载（带进度的体积/速度/剩余时间）→ 本地无损 M4A → 现有 ASR；独立音轨候选与 B 站字幕策略不变。实验室代码与 `remote_audio_probe`  instrumentation 保留。
- **黑洞进度**：活动卡片统一展示 2dp 线性进度条（可计量为百分比，不可计量为不确定动画并附已耗时）；`DistillProgress` / 前台通知共享同一进度源，阶段包括下载、抽帧、M4A 提取、分片转写、视觉锚点与 AI 分块整理。
- **黑洞进度 RUNTIME（移交 Codex，产品提交 `63aa241`）**：本机 `bash tools/dev_verify.sh check --runtime` 通过（deterministic + runtime）。合成 AVD `BuguSmokePhase02`、core 流水线末尾阶段 `chaos_progress`；仪器结果 `behavior-chaos-progress.txt` 与截图目录 `.engineering/reports/runtime-core-20261128-050725/chaos-progress/`（含 `01-dual-active-indeterminate.png` 双任务活动条、`02-finished-no-bar.png` 完成后无活动条、`05-failed-idle.png` HTTP 500 失败态）。短链 TEXT 双分享 + loopback Ollama 卡住首请求验证：双卡「取消」与线性条、不确定进度采样、通知与卡片文案抽样一致、完成后前台服务结束且无活动「取消」/ProgressBar。仪器与 `tools/android_runtime.py` 变更见本分支提交「黑洞进度 RUNTIME 验收」（产品行为仍以 `63aa241` 为基准）。**未独立 RUNTIME 覆盖**：（1）真机/带计量阶段（下载、分片转写等）的**确定性百分比条渲染**——冒烟 TEXT 路径不产出 `unitCompleted`/`percent`，计量逻辑以 `DistillProgressSupportTest` 与既有实现为准；（2）用户点击卡片「取消」后进度动画立即停止——模拟器多卡/串行队列下未建稳定 UI 取消用例，仅覆盖失败与完成归零。**未改动**产品决策、六项/导航/纸张契约、`check_baseline.json` 棘轮与既有 `runtime-core-*` 报告；本轮未推送远端。
