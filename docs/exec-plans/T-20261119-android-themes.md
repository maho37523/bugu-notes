# Android 三套双模主题与编辑器视觉

2026-11-19。状态为待体验验收，离线和合成设备验证通过。本聊天 Codex 负责 Android 主题及编辑器、对话、设置和共享组件的视觉改动，已释放写入范围。

- 用户提供 Delta Spec 并要求实施。六组色板按给定值映射到 Dsh 和 Material 3。风格默认晨雾纸感，模式默认跟随系统。设置内分别选择并持久化，系统栏随实际模式调整。
- Android 界面统一引用主题色。编辑工具、对话输入和抽屉以容器色与圆角建立层次。保留编辑器的原生输入和正文原始 Markdown。
- 边界为 Android 外观与独立偏好。Room、迁移、业务备份、请求协议、依赖、应用身份和 Web 原型在范围外。
- 起点是 `codex/chatgpt-subscription-login` / `56e10de3e9eb2bf25187d692ea23e65c946b4830` 的当前工作树，暂存区为空。历史任务已释放相关写入，可见项目会话无其他正在写入的任务。开工 quick 通过。95 项开工源码、边界文件及指纹已校验保存于 `.engineering/reports/android-themes-20261119/before/` 与 `before-sha256.json`。
- 先接通主题配置、系统栏和设置，再替换界面色和调整正文及工具栏。验证使用现有缓存和隔离源码，执行 Kotlin 编译、Lint、相关回归、颜色扫描与合成设备走查。回退只逆向本轮差异，保留开工已有修改。

## 实施结果

- `AppContainer.kt` 使用独立 SharedPreferences 文件保存风格和模式，Flow 在应用根部驱动同一组 Dsh 与 Material 3 角色。`MainActivity.kt` 应用实际模式和相应的系统栏图标。两份 `res/values*/themes.xml` 提供跟随系统的窗口启动底色。
- `Theme.kt` 定义六组色板及共用容器形状。`DshApp.kt` 和 `Screens.kt` 接入设置页顶部的模式分段按钮和三栏预览卡片。侧栏快捷开关保存显式浅色或深色。
- `NoteEditorScreen.kt`、`ContinuousNoteEditor.kt` 和 `LiveMarkdownEditor.kt` 统一正文与标题的 22 dp 横边距，原生正文使用 17 sp 字号与约 28 sp 行高。工具栏以 20 dp 顶角和容器色区分层次。格式状态复用现有 Markdown 解析，原有空行随正文行高加宽，无需改写原始文本。API 29 及以上原生光标与拖柄随主题着色。
- `ChatScreen.kt` 加大消息间距并弱化输入区和引用抽屉的边框。`Components.kt`、`VoiceScreen.kt`、`ApiSettingsScreen.kt`、`ChatGptSettingsScreen.kt` 和 `MemoryScreen.kt` 将原有固定背景、文字、按钮和状态颜色改为语义角色。设计清单 `design/SHA256SUMS` 仅更新已列入清单的主题源码指纹。

## 验证

- `GRADLE_USER_HOME=/private/tmp/bugu-quality-offline-gradle.KFL5Lm python3 tools/check.py baseline` 退出 0。报告 `.engineering/reports/20261119-100545-732111/summary.json` 列出同源输入指纹、JDK 21、SDK 35、Gradle 8.9 和隔离目录。Debug 主包、测试包、Lint、工具自检、六组回归及 Room 11 导出比对均通过。Lint 为 0 错误、5 条既有警告。
- 同一隔离副本单独执行 `./gradlew compileDebugKotlin --offline --no-daemon` 退出 0，实际编译见基线的 `build.log`，单独调用见 `.engineering/reports/android-themes-20261119/compileDebugKotlin.log`。
- 六组色板的 42 个指定角色色逐项匹配。生产 Kotlin 共替换主题文件外的 28 个十六进制色值、16 处固定黑白与一处原生固定蓝色，复扫结果为零。开工指纹确认 Room 导出、网络与 AI、Gradle 配置及 Web 样式与开工一致。
- 在新建的离线 `BuguSmokeThemes1119` Android 15 合成设备运行最终同源 APK，安装包 SHA-256 为 `85fc64ec64a3f1e97ee347d387d9072f5b648fdc2291e88d66bf45a5872be140`。检查六套画布色、卡片选中状态与描边、偏好经强停重开保留、跟随系统实时切换、强制浅色优先级、状态栏图标明暗、系统栏外观标志、编辑器粗体高亮和附件菜单。浅色及深色对话、引用抽屉背景及标题正文色均已核对。证据见 `.engineering/reports/android-themes-20261119/device-final/summary.json`、XML 和截图。
- 模拟器三键任务栏的按钮颜色由系统模式控制。真机、旧版 Android 和真实中文输入法体验待验收。

## 交接

分支和提交基线沿用开工状态。最终 19 路径的增量差异及指纹保存在 `.engineering/reports/android-themes-20261119/current-change.patch` 与 `integrity.json`，回退仅处理该差异并保留后续改动。离线 Gradle 与合成 AVD、独立 ADB 均已退出。下一步是经授权的真机体验验收。
