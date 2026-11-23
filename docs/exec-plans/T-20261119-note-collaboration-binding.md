# 单篇笔记 AI 协作绑定与目录净化

2026-11-19，待体验验收。本聊天 Codex 负责本轮实施与集成。用户明确要求按第二阶段 Delta Spec 实施 Room 11→12、单篇笔记协作历史、话题重置、目录及搜索过滤，并执行 Kotlin 编译。

起点为 `codex/chatgpt-subscription-login` / `56e10de` 的当前工作树，暂存区为空，保留前序未提交差异。相关前序任务已释放写入。开工 quick 通过。拟改文件的开工副本在 `.engineering/reports/note-collaboration-binding-20261119/before/`。

1. 加入无损迁移和 Room 导出，核对旧笔记、独立对话和消息保留，以及可证实的旧协作线程回接。
2. 在 Room 事务中复用和重置笔记线程，覆盖空白稿首发、后台写入及笔记彻底删除。
3. 编辑器自动恢复历史，目录、搜索、归档、回收站和独立对话入口排除内部线程。
4. 在隔离副本编译并验证迁移、回归及版本一致性。只使用合成数据和现有离线依赖。

写入范围为对应 Android Room、仓储、编辑器与目录入口、旧备份的绑定兼容、现有回归及本任务文档。原生输入同步、500ms 防抖、应用身份、Gradle 依赖、真实数据、设备安装和在线发送属于保护范围。回退依据本轮增量，保留开工差异；已经升级的数据需要来源受保护的兼容副本。

## 实施结果

- Room 12 包含显式 11→12 迁移与 `index_chat_sessions_boundNoteId`。旧线程迁移以首条请求的单笔记快照、现存笔记 ID、生成式标题和草稿状态核对归属。同笔记的可识别活动线程按消息顺序接续到最新一条。其他旧话题保留记录，已归档或删除的已识别旧话题保留为历史记录。
- 编辑器每次进入时读取本篇笔记的活动话题和历史。现有编辑器为未落库的草稿预分配 UUID，首次确认发送时使用该 ID，在同一事务内落库笔记、绑定会话并提交首条消息与生成占位。话题重置在同一事务软删除旧话题并新建空话题。笔记移动时同步会话位置，永久删除时清理新旧话题、消息及会话草稿。
- 活动、最近、归档、回收站、目录与工作区搜索均筛除内部线程。对旧数据，缺少可靠归属、已手动改名、有独立草稿或原笔记未落库的对话沿用独立入口，保留原有访问方式。协作回复通知进入原笔记。
- 业务 ZIP 外层仍为 version 1，schema 12 备份保留绑定。读取旧备份时，schema 11 的可识别协作记录沿用迁移判定。未触及原生编辑同步和 500ms 防抖段。

## 本轮文件

| 路径 | 变更 |
| --- | --- |
| `android/app/src/main/java/com/dspro/android/data/Models.kt` | 为领域会话透传笔记绑定。 |
| `android/app/src/main/java/com/dspro/android/data/notes/NotesEntities.kt`、`NotesDatabase.kt`、`LegacyNoteCollaborations.kt` | 列、索引、迁移注册及旧协作历史接续。 |
| `android/app/schemas/com.dspro.android.data.notes.NotesDatabase/12.json` | Room 12 导出。 |
| `android/app/src/main/java/com/dspro/android/data/notes/ChatDao.kt`、`ChatRepository.kt`、`NotesRepository.kt` | 事务复用、重置、延迟落库、位置同步、清理及独立对话过滤。 |
| `android/app/src/main/java/com/dspro/android/data/notes/BackupService.kt`、`WorkspaceSearchService.kt` | 绑定的备份恢复与搜索范围。 |
| `android/app/src/main/java/com/dspro/android/ui/DshApp.kt`、`ChatScreen.kt`、`LibraryScreen.kt`、`notes/NoteEditorScreen.kt` | 抽屉加载、话题切换、草稿界面与目录过滤。 |
| `android/app/src/androidTest/java/com/dspro/android/testing/BackgroundFeatureChecks.kt` | 增加重进笔记、话题重置、空白稿首发和关闭抽屉后生成验证。 |
| `android/tools/regression/test_room_migration_v6.py`、`tools/regression/migration019.py` | 合成早期升级、实际 Room 11 导出与最终列和索引比对。 |
| `tools/regression/lifecycle019/Database.kt`、`Room.kt`、`run.sh`、`MigrationChainChecks.kt`、`Test.kt` | 升级链、旧会话、绑定生命周期及 ZIP 往返回归。 |
| `tools/check.py` | 完整基线校验 Room 12 导出。 |
| `ARCHITECTURE.md`、`docs/current-state.md`、`docs/product.md`、`docs/quality.md`、`docs/exec-plans/README.md`、本文件 | 更新当前架构、行为、验证口径和交接。 |

## 本地验收记录

- 2026-11-19，JDK 21、SDK 35、Gradle 8.9 和既有离线缓存。开工 quick 通过。最终 `GRADLE_USER_HOME=/private/tmp/bugu-quality-offline-gradle.KFL5Lm python3 tools/check.py baseline` 在全新隔离副本退出 0。实际 Kotlin 编译 0 错误、8 条既有警告，Lint 0 错误、5 条既有警告。工具自检、构建、迁移、生命周期、编辑器、网络、ZIP、历史迁移全部通过，Room 12 导出逐字节一致。报告见 `.engineering/reports/20261119-153836-213735/summary.json`。在同一隔离副本单独执行 `./gradlew compileDebugKotlin --offline --no-daemon` 退出 0，日志为本任务报告目录中的 `final-compileDebugKotlin.log`。
- 前两次基线构建和 SQL 迁移通过，JDBC 回归先因测试 JSON 替身缺少 `getInt`，随后因旧测试主函数超过 JVM 方法大小上限失败。已复用现有 JSON 读取方式并将新增回归移入独立函数，最终基线通过。首次受限沙箱禁止 Gradle 本机进程通信端口，获准后在隔离副本复跑。
- Android 15 专用合成 AVD `BuguSmokeNoteBinding35` 实际从上一阶段调试 APK 覆盖升级到本轮同源包。核对了 schema 12、Room identity hash、索引、旧笔记和独立消息保留，以及两个旧协作线程历史合并。证据为本任务报告目录中的 `android-room-upgrade.json`。
- 同源调试包和测试包通过 `android_callback.py --editor-collaboration --expected-api 35`。合成环回 SSE 覆盖原选区写入和撤销、重新进入笔记加载历史、清空话题、空白笔记首发、关闭抽屉后的终态写入和独立对话存笔记。报告见 `android-editor-final/summary.json`。主 APK SHA-256 为 `7d633174a1ac62595c9f7897eddf2fb0a7676d8688331eb91d2c05af233de719`。

- 同一合成设备通过目录与搜索界面走查。验证「全部」「对话」均保留独立对话，搜索能返回笔记和独立消息，旧协作标题和消息不会出现在结果中。证据为本任务报告目录中的 `directory-all.xml`、`directory-chats.xml` 与 `search-*.xml`。

真实设备、真实历史库和线上服务的体验仍待验收。无待决定的实现项。未提交或发布，前序工作树差异已保留。回退审查本任务报告目录中的 `current-change.patch`，升级后的数据库使用受保护的旧版副本恢复。

隔离构建、Android 15 合成模拟器与本轮专用 ADB 均已退出。本聊天已释放写入。

2026-11-19 调试包已归档为 `.engineering/apk/Bugu-Notes-v0.6.4-Note-Collaboration-Binding-debug.apk`。版本为 0.6.4 / 22，包名为 `com.dspro.android`。Android v2 签名校验通过，文件与上述 Android 15 合成设备验收包逐字节一致。
