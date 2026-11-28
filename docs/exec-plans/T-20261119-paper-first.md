# Android 页面身份与纸张优先第一阶段

2026-11-19，待体验验收。本聊天 Codex 负责本轮实施与集成，已释放写入。用户明确要求按 Delta Spec 实施并验证，范围为 Android 根路由、目录、笔记编辑器与独立对话。

起点为 `codex/chatgpt-subscription-login` / `56e10de` 的当前工作树，暂存区为空，沿用已有修改。前序相关任务已交接，仅本聊天在项目中活跃。开工 quick 通过。拟改文件前副本与保护指纹保存在 `.engineering/reports/paper-first-20261119/`。

依次拆分并核对冷启动、来源栈与直达入口，调整目录和创作入口，再折叠编辑器工具、收口对话上下文。验收覆盖目录当前路径创建、来源恢复、编辑工具与 AI 撤销位置、临时对话提示与资料胶囊。验证在隔离副本进行，包括 Kotlin 编译、构建及 Lint、编辑器与生命周期回归，以及条件具备时的合成模拟器检查。

允许修改相关 Android UI、定向导航回归和任务文档。Room、原生输入同步、500 毫秒保存、网络协议、后台生成和 Gradle 依赖属于保护范围。回退仅撤销本轮差异，并保留开工已有及后续独立修改。

## 实施文件与行为

| 文件 | 改动 |
| --- | --- |
| `ui/WorkspaceLocation.kt`、`ui/DshApp.kt` | 区分笔记、独立对话、归档和回收站身份。冷启动根据偏好进入内容，优先恢复来源位置。旧保存位置中的 `Chat` 按其笔记标识转换为新路由。移除任务、插件及语音入口的根挂载。 |
| `ui/WorkspacePreferences.kt` | 按项目记住最近可用笔记。恢复整份备份时清空这些本地位置记录。 |
| `ui/LibraryScreen.kt` | 单行项目顶栏与轻筛选，最近笔记进入滚动列表，右下为独立对话和新笔记，列表底部预留 88 dp。根目录仍能新建文件夹。 |
| `ui/notes/ContinuousNoteEditor.kt`、`ui/notes/NoteEditorScreen.kt` | 默认收起格式与插入面板，固定历史操作和 AI 协作。AI 撤销由正文底部定位，随整个工具坞的高度调整。 |
| `ui/ChatScreen.kt` | 独立对话顶部提供标题、模型、新建与目录，资料或引用集中到 32 dp 高胶囊条。空对话的三个快捷指令填入草稿。编辑器抽屉复用消息与输入组件。 |
| `tools/regression/quality_closure_ui.py`、`android/app/src/androidTest/java/com/dspro/android/testing/BackgroundFeatureChecks.kt` | 适配新路由和工具入口，补测冷启动和当前位置、资料条以及展开工具栏上方的 AI 撤销。 |

上表 `ui/` 路径相对 `android/app/src/main/java/com/dspro/android/`。目录正常的新建直接进入目标内容，已有未发草稿和失效位置继续走确认。独立对话左上角返回来源或目录；侧栏从目录打开。快捷指令填入草稿供编辑，发送使用现有确认链。

## 实际验证

- 2026-11-19，JDK 21、SDK 35、Gradle 8.9 与现有离线缓存。在全新隔离副本执行 `GRADLE_USER_HOME=/private/tmp/bugu-quality-offline-gradle.KFL5Lm python3 tools/check.py baseline`，退出 0。Kotlin 实际编译为 0 错误、8 条既有警告，调试包、测试包、Lint（0 错误、5 条警告）、6 项回归及工具自检均通过，Room 11 导出一致。编译后在同一副本执行 `./gradlew compileDebugKotlin --offline --no-daemon`，退出 0，目标为最新状态。完整证据为 `.engineering/reports/20261119-130548-176589/`，单独命令日志为 `.engineering/reports/paper-first-20261119/compileDebugKotlin.log`。
- 默认沙箱首次阻止 Gradle 的本地通信，获准本机套接字后离线重跑。首轮合成测试发现引用半屏时确认区可落到导航栏后方；已改为展开引用面板并为确认区预留列表空间。首轮截图及问题复现留在 `.engineering/reports/paper-first-20261119/ui-first/`。
- 最终同哈希调试包在专用 Android 15 合成设备 `BuguSmokePaper35` 通过 8 组界面回归。涵盖空白笔记与最近笔记冷启动、对话偏好冷启动、当前目录新建与旧草稿保留、搜索和跨项目来源复原、双链与旋转或 Activity 重建、独立回复存笔记、格式栏横滑、三个上下文胶囊同一行、预览和清除、版本写入失败后重试。证据、截图和 APK 指纹见 `.engineering/reports/paper-first-20261119/ui-final/`。
- 同设备另测已选非空项目中新建笔记与独立对话，SQL 核对两者归属。侧栏进出归档、回收站后仍回该项目目录。证据在 `.engineering/reports/paper-first-20261119/project-routes-final/`。
- 同哈希 APK 和测试包通过 `android_callback.py --editor-collaboration --synthetic-tls`。展开格式栏后进行两轮本地环回生成，核对选区和全文、写回、持久化和撤销。可见节点的边界断言确认 AI 撤销位于展开栏上方，四秒后提示消失。第一轮因夹具别名错误而未完成握手，随后遇到该次遗留同名合成会话。使用匹配别名的证书在清空专用 AVD 应用数据后通过。报告在 `.engineering/reports/paper-first-20261119/ai-undo-clean/`。
- 检查 176 个 Android 与工具文件和最终隔离输入匹配，开工保护文件中的 Room、网络客户端、请求协议、生成协调器与原生 Markdown 实现指纹一致。另逐段比较 `NoteDocument`、保存防抖及生命周期保存段。最终文档链接、资产和空白检查通过。

## 交接

版本沿用 0.6.4 / 22。最终增量补丁与文件指纹见 `.engineering/reports/paper-first-20261119/current-change.patch`、`integrity.json`。回退前审查补丁并保留对应文件的后续独立修改。隔离构建、合成模拟器与本轮独立 ADB 已退出，工作树已有的修改已保留。下一步是用户体验验收，范围为真机视觉、真实中文输入法和服务商。没有待决定的实施项。
