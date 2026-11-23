# T-20261109：代码技术债与功能残留审查

2026-11-09，完成。本聊天 Codex 仅写入本记录及任务索引，业务与测试源码只读。

用户调用 review，要求从代码角度检查技术债、未使用的接口和已删功能残留。检查 Android 生产入口、资源、数据与协议兼容路径、回归工具及独立 Web 演示。以调用、状态写入、平台入口和兼容测试为准，输出可操作发现和验证边界。

起点为 `codex/chatgpt-subscription-login` / `56e10de` 及工作树既有 105 项状态记录，暂存区为空。审查以磁盘当前版本为准，包含已存在的未提交修改；占用核对以任务索引及最新候选交接为依据，索引已在隔离目录保存前副本。

先核对生产调用图和版本需求，再用隔离副本验证重点风险；保留原代码、测试、迁移、备份及资产。仅回退本文和本轮新增的索引行即可撤回报告。

## 优先处理的缺陷

### P2 永久删除的附件仍进入业务备份，累积后可使备份失败

永久删除或回收站过期清理应移除已无业务归属的附件，同时保护仍由其他笔记、历史或聊天引用的文件。当前 `permanentlyDelete` 清除笔记、版本、标签、双链及提醒，附件记录没有随归属移除。备份从整张 attachments 表取行，并遍历整个附件目录，连无归属文件也计入 100 MiB 上限。独立 SQLite/JVM 探针创建并永久删除五篇合成附件笔记，实际导出的 ZIP 仍包含全部五条附件记录和五份文件，笔记数为零。将五份遗留文件分别扩至 22 MiB，导出失败并报告超过容量。既有复制回归验证了删除原笔记后副本应保留文件，未检查删除最后引用后的结果。

修复应先明确活动草稿、消息快照、笔记历史和复制共用文件的引用规则，再清理失去归属的行及真正无人引用的文件。回归需同时覆盖最后一个引用消失与仍有共用引用两种情况，保留对旧 ZIP 的读取。见 [NotesRepository.kt 第 153 行](../../android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt#L153)、[BackupService.kt 第 21 行](../../android/app/src/main/java/com/dspro/android/data/notes/BackupService.kt#L21)、[现有附件回归第 536 行](../../tools/regression/lifecycle019/Test.kt#L536)。

### P2 Web 演示清理同源的其他 Service Worker 和缓存

在相同域名、协议和端口以不同路径部署多个应用时，演示的维护操作应限于自身。localhost 打开演示会遍历并注销同源的全部注册，其他域名上演示的 Service Worker 激活时则删除所有名字不等于 `dsproto-v1` 的同源 Cache Storage 条目。执行实际初始化和 activate 回调的 Node VM 探针分别观察到 `/unrelated/` 注册被注销以及 `unrelated-cache` 被删除。潜在影响为同源其他页面丢失离线能力或缓存，仅涉及 Web 演示。应按自身脚本与 scope 筛选注册，清理明确属于演示的旧缓存。见 [app.js 第 2715 行](../../prototype/app.js#L2715)、[sw.js 第 19 行](../../prototype/sw.js#L19)。

### P3 Markdown 导入还在读取已移除页面的文件夹状态

设置中的导入明确显示「保存到当前工作区和选中文件夹」。当前目录树只更新 `libraryFolderId`，导入启动和完成校验却读取 `NotesViewModel.currentFolder`。后者以 null 初始化，切换项目时清空，设置非空值的 UI 只存在于无入口的旧分类页。因此从目录选中文件夹再进入设置导入时，源码显示导入会落到当前项目的根目录。完成回调也使用同一个过期状态，无法判断当前目录是否已变。应捕获实际目录选择并沿现有 scope 校验保存，补上选中目录及选择器期间范围变化的回归。此项为静态查证。见 [设置文案第 372 行](../../android/app/src/main/java/com/dspro/android/ui/Screens.kt#L372)、[DshApp.kt 第 1319 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L1319)、[导入第 1446 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L1446)、[回调第 382 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L382)。

### P3 双链索引与实际打开规则不一致

编辑器按当前项目查找 `[[标题]]`，写索引用全库标题查找，新建笔记时还按标题全库更新已有索引。合成探针在 A 项目创建目标及引用，随后在 B 项目新建同名目标，A 项目的既有 `note_links.toNoteId` 随即指向 B，而模拟编辑器调用仍打开 A 的笔记。现有生产 UI 未见反链查询消费者，已确认的影响是持久索引和导出数据错误，用户点击链接仍按项目打开。这条旧写入链同时牵涉旧 ZIP 的 `note_links` 校验。先确认是否保留反链索引，再决定统一按项目解析并修复旧记录，或只保留兼容读取。见 [NotesRepository.kt 第 390 行](../../android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt#L390)、[NotesDao.kt 第 180 行](../../android/app/src/main/java/com/dspro/android/data/notes/NotesDao.kt#L180)、[编辑器第 476 行](../../android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt#L476)。

## 当前候选中的无入口代码与接口

| 范围 | 调用证据与处理边界 |
| --- | --- |
| P3 旧分类、独立归档及回收站 | `Screen` 初值为 Chat，通知定位只接收笔记和对话。侧栏及设置均用 `Screen.Library` 加相应分区，找不到把 `screen` 设为 Categories、Archived 或 Trash 的生产入口。HEAD 仍能从侧栏进入 Categories，当前候选已删掉该入口。旧 `NotesScreen`、`ArchivedChatsScreen` 和 `TrashScreen` 可以按链整理。当前目录、引用选择及搜索仍用 `NotesViewModel` 的数据，需保留对应 Flow。根界面还持续收集没有渲染消费者的 `noteItems`，会保留旧列表计算。见 [DshApp.kt 第 228 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L228)、[侧栏选择第 783 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L783)、[分类分支第 1349 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L1349)、[独立归档分支第 1499 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L1499)。 |
| P3 Android 演示功能 | `Screen.Tasks`、`Screen.Plugins` 和 `DshSheet.More` 只有渲染分支，`showVoice` 初始化及结束时都为 false。聊天没有发出 Share/Speak 动作的按钮。任务和插件种子仍在根界面初始化，旧模拟会话、回答、来源和推理生成函数没有调用。可按不可达功能整体整理，Web 演示拥有自己的入口。见 [DshApp.kt 第 276 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L276)、[任务分支第 1395 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L1395)、[聊天动作第 1638 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L1638)、[语音分支第 1752 行](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt#L1752)、[MockData.kt 第 108 行](../../android/app/src/main/java/com/dspro/android/data/MockData.kt#L108)。 |
| P3 测试仍调用淘汰的生产入口 | `ChatRepository.saveSession` 只剩合成测试调用，会清空再重写全部消息，而实际发送与生成按消息和尝试归属写入。旧 `setAutomaticTitle` 与其 DAO 没有当前调用。网络回归仍直接测 `parseChatSseChunk`、`parseApiModelCatalog`，实际使用 `ChatStreamDecoder` 和 `parseApiCatalogModels`。编辑回归仍测 `NoteLineRenderer`、`wrapLongAsciiRuns`、`liveBlocks`，当前输入使用 `LiveMarkdownBody`。这些回归文件也有真实生产链断言。先迁移独有断言到现行路径，再移除只为测试保留的实现。见 [ChatRepository.kt 第 113 行](../../android/app/src/main/java/com/dspro/android/data/notes/ChatRepository.kt#L113)、[网络回归第 210 行](../../tools/regression/network021/ProtocolTest.kt#L210)、[编辑回归第 97 行](../../tools/regression/editor018/Editor015.kt#L97)、[原生编辑器第 733 行](../../android/app/src/main/java/com/dspro/android/ui/notes/LiveMarkdownEditor.kt#L733)。 |
| P3 其他无调用的内部入口 | `ContextSnapshotService.asSystemContext` 无调用，现有请求把资料作为引用内容，快照编解码仍被业务备份和重试使用。容器仍构建 `MarkdownImportService`，但设置直接调用 Repository。还确认了 `NotesRepository.addRevision`、`SidebarContent`、`NotesDao.existingFolder`、`NotesDao.clearFolderFromNotes`、`ChatDao.clearFolderFromTemporaryDrafts` 等无生产调用。此结论限于当前工作树和可见历史，部分接口曾在旧生产链使用。见 [ContextSnapshotService.kt 第 77 行](../../android/app/src/main/java/com/dspro/android/data/notes/ContextSnapshotService.kt#L77)、[AppContainer.kt 第 35 行](../../android/app/src/main/java/com/dspro/android/AppContainer.kt#L35)、[NotesRepository.kt 第 340 行](../../android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt#L340)、[Sidebar.kt 第 101 行](../../android/app/src/main/java/com/dspro/android/ui/Sidebar.kt#L101)、[NotesDao.kt 第 103 行](../../android/app/src/main/java/com/dspro/android/data/notes/NotesDao.kt#L103)、[ChatDao.kt 第 41 行](../../android/app/src/main/java/com/dspro/android/data/notes/ChatDao.kt#L41)。 |
| P3 无引用的 Android 派生资源 | Lint 报告 `R.drawable.bugu_title_dark` 无使用。实际词标用 `bugu_title`，设置的深色图标用 `bugu_logo_dark`。可以单独评估移除 APK 中的未使用派生文件，设计原件及校验值受保护。见 [未用资源](../../design/brand-legacy/bugu_title_dark.png)、[Components.kt 第 79 行](../../android/app/src/main/java/com/dspro/android/ui/Components.kt#L79)、[Screens.kt 第 386 行](../../android/app/src/main/java/com/dspro/android/ui/Screens.kt#L386)。 |

明确需要区分的旧代码包括 Room 迁移、业务 ZIP 6–11 的读取和转换、快照解析、包身份、Android Manifest 触发的服务及广播。MiMo 的内置入口等待厂商确认，合成协议覆盖与产品任务均有明确用途。历史原型和设计源文件属于独立资产。上述部分依各自的兼容或产品约定保留。见 [NotesDatabase.kt](../../android/app/src/main/java/com/dspro/android/data/notes/NotesDatabase.kt)、[AndroidManifest.xml](../../android/app/src/main/AndroidManifest.xml)、[P4–P7 实施任务](T-20261109-android-feedback-p4-p7.md)、[资产清单](../assets.md)。

## 验证与交接

- 初次 `python3 tools/check.py baseline` 的工具自检通过，默认沙箱阻止 Gradle Wrapper 缓存锁，随后在独立缓存中也因沙箱阻止 Gradle 本机套接字而失败。仅对离线基线命令获取所需权限后复跑成功。在全新隔离副本用 JDK 21、SDK 35、Gradle 8.9 运行，构建 Debug 与测试 APK、Lint、工具自检及迁移、生命周期、编辑器、网络、ZIP、历史 v6 六组回归全部退出 0。Lint 0 错误、6 条警告，含上述无用资源，其余为 Compose 参数、长 vector 及依赖警告。依赖的 TLS 警告仍需运行路径证据。APK SHA-256 为 `6762f0ed54700a5115338f9738c07fb36df834c38c6ae32ec0722fd8315559a0`，与现有整合候选记录一致。本机报告和输入清单位于 `.engineering/reports/20261109-223722-046723/`。
- 在隔离副本的生命周期测试夹具尾部追加探针，用相同生产 Repository、DAO、ZIP 服务和当前构建生成的 Room SQL，运行 `bash tools/regression/lifecycle019/run.sh`，退出 0。附件探针走回收站及永久删除，再调 export/inspect，最后以 110 MiB 合成遗留文件复查容量。双链探针比较 `backlinks` 和 `findOrCreateByTitle` 返回值。探针断言描述上面观察到的缺陷结果。临时日志为 `/tmp/bugu-code-review.xayjb2/probes.log`。
- `node --check` 对 Web 的两个脚本均通过。Node VM 以两条同源注册、三项缓存执行实际脚本路径，两个越界清理现象均复现。未运行浏览器交互、Android 设备、真实数据迁移、真实账号或在线推理。未对全部历史发行包做反编译或调用考古。
- 仅改本报告及索引行。最终核对 quick、Git 差异空白及任务状态。171 项源码与工具输入的开工前后哈希一致，除本次两份审查文档外，272 项基线输入仍与复测清单一致。审查结论完成，写入已释放，验证进程已退出。后续修复以明确授权为前置，优先处理附件和备份边界，再按已移除入口逐链清理。
