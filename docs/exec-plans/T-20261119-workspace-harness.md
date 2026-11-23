# 素笺主题与工作区 AI Harness

2026-11-19。待体验验收，离线和 Android 15 合成设备验证通过。本聊天实施用户确认的 Delta Spec。涉及 Android 品牌、主题、独立对话和相关回归。以当前含未提交修改的工作树为基线，前副本和 Git 状态保存在 `.engineering/reports/workspace-harness-20261119/`。开工 quick 通过。保留 Room、依赖、原生笔记编辑和业务备份结构。

先接通主题色与透明徽标，再将当前工作区授权、静默环境清单、至多三次工具调用和动作记录接入独立对话。沿用独立对话生成所有权和发送确认。通过离线隔离编译、回归与合成数据核验。回退仅审查本次差异。


## 变更与接入

- 启动图标使用两片实心圆角信笺和朱砂印章，系统主题图标复用同形前景。启动底色沿用既有暖米白。侧栏和关于页复用 DshWordmark 中的透明 Canvas 徽标，线条和印章分别从当前主题的 onSurface 与 primary 取色。
- 对话顶栏使用 onBackground，保存状态使用 onSurfaceVariant。回复星标、引用线、发送和停止按钮都读取当前主题。回到最新采用不透明高层容器色、描边、阴影和向下箭头。
- DshApp 在 DeepSeek、ChatGPT 的独立对话发送链冻结工作区和发送目标。无手选笔记时自动生成环境清单首屏，经发送确认后作为参考数据发给模型。静态系统消息声明四项工具。用户可在发送预览关闭工作区能力。归档项目、归档目录、跨项目资料及项目排除项受限。
- GenerationCoordinator 在现有生成链中最多接收三次完整工具调用，再要求模型输出正文。工具返回和简要动作记录使用实际结果，新建按发送 ID 幂等。服务在 Room 事务中校验项目、对话与 attempt，新建和动作记录原子提交。动作胶囊只记录名称、操作结果和笔记链接，历史业务快照仍按 v1 读取。
- 概览每页最多 32 个目录和 16 篇笔记，搜索每页最多 16 条。摘要长度上限为 150，单篇读取按 UTF-16 最多返回 6000 个代码单元，并在字符边界截断。每次发送最多新建一篇，原发送的重新生成复用同一个 ID。

## 完整文件清单

路径相对于项目根。按前副本比对得到，包含本次新增、修改与移除。

### 新增

- `android/app/src/main/java/com/dspro/android/data/WorkspaceHarnessProtocol.kt`
- `android/app/src/main/java/com/dspro/android/data/WorkspaceHarnessStream.kt`
- `android/app/src/main/java/com/dspro/android/data/notes/WorkspaceHarnessService.kt`
- `android/app/src/main/java/com/dspro/android/ui/components/SujianBrandMark.kt`
- `docs/exec-plans/T-20261119-workspace-harness.md`
- `tools/regression/lifecycle019/WorkspaceHarnessChecks.kt`
- `tools/regression/network021/WorkspaceHarnessStreamTest.kt`

### 修改

- `ARCHITECTURE.md`
- `android/app/src/main/java/com/dspro/android/AppContainer.kt`
- `android/app/src/main/java/com/dspro/android/background/GenerationCoordinator.kt`
- `android/app/src/main/java/com/dspro/android/data/RequestContext.kt`
- `android/app/src/main/java/com/dspro/android/data/notes/ChatRepository.kt`
- `android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt`
- `android/app/src/main/java/com/dspro/android/data/notes/WorkspaceSearchService.kt`
- `android/app/src/main/java/com/dspro/android/ui/ChatScreen.kt`
- `android/app/src/main/java/com/dspro/android/ui/Components.kt`
- `android/app/src/main/java/com/dspro/android/ui/DshApp.kt`
- `android/app/src/main/java/com/dspro/android/ui/Theme.kt`
- `android/app/src/main/res/drawable/ic_launcher_foreground.xml`
- `android/app/src/main/res/mipmap-anydpi/ic_launcher.xml`
- `design/README.md`
- `design/SHA256SUMS`
- `docs/assets.md`
- `docs/exec-plans/README.md`
- `docs/product.md`
- `tools/regression/lifecycle019/Test.kt`
- `tools/regression/lifecycle019/run.sh`
- `tools/regression/network021/run.sh`

### 移除

- `android/app/src/main/res/drawable/ic_sujian_mark.xml`


## 验证

- 完整离线基线在 JDK 21、SDK 35 和 Gradle 8.9 隔离副本完成。主包、测试包、Lint、迁移、生命周期、编辑器、网络、ZIP 和历史迁移通过。Room 12 导出与基线一致，Lint 0 错误、5 条既有警告。报告位于 `.engineering/reports/20261119-193241-919782/summary.json`。
- 同源隔离副本独立执行 `./gradlew compileDebugKotlin --offline --no-daemon`，退出 0。日志位于 `.engineering/reports/workspace-harness-20261119/compileDebugKotlin.log`。ChatScreen.kt 与共享引用组件无硬编码橙色色值。
- JDBC 回归覆盖合法范围、归档祖先、标签、读取上限、重试去重和动作持久化。合成模型流验证分段工具帧、只执行完整流、引用标记转义和三轮上限。
- Android 15 专用合成模拟器核对了三套主题的明暗六种组合、顶栏、回到最新、动作胶囊跳转、环境资料披露和授权开关。用同源主包和隔离测试包验证真实 Android 内存 Room 事务中的读笔记、新建、工具续轮和动作持久化，并通过既有笔记协作选区、回写和单步撤销回归。主包 SHA-256 为 `9ef559f74cdf8d587f1f7f003fe9047039c787a7510271ac8888e3f74630ed62`，报告位于 `.engineering/reports/workspace-harness-20261119/`。

真机及 DeepSeek、ChatGPT 真实服务端模型行为仍待验收。保持应用身份、Room 12、备份格式及 Gradle 依赖。回退只审查 `.engineering/reports/workspace-harness-20261119/current-change.patch` 与前副本。隔离构建与本任务 ADB、模拟器均已结束，本聊天已释放写入。

按用户要求归档调试 APK 为 `.engineering/apk/Sujian-v0.6.4-Workspace-Harness-debug.apk`。包名为 `com.dspro.android`，版本为 0.6.4 / 22。Android v2 签名校验通过，归档文件与 Android 15 合成设备验收包逐字节一致。
