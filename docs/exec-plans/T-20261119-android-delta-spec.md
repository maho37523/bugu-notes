# Android 暗色标题、编辑器与多厂商接入

日期：2026-11-19。状态：待体验验收（离线与 Android 15 合成回归通过）。负责人和集成人：本聊天 Codex。

用户通过本轮 Delta Spec 授权修复目录标题对比度、隔离编辑器滚动与 Markdown 样式刷新、实现 Claude 和 Gemini 思考流及十一项厂商预设与模型目录。范围包括 DshApp、原生编辑器、连接设置与协议路由、Ollama 环回网络配置、针对性离线回归与交接文档。排除 Room、备份、应用身份、Gradle 依赖、真实账号请求、真机安装和发布。

起始分支 `codex/chatgpt-subscription-login`，HEAD `56e10de`，工作目录已有未提交修改，上批工作区任务已释放写入。改前副本和校验位于 `.engineering/reports/delta-spec-20261119/before/` 与 `before.json`。本轮仅按文件差异回退，保留前序与后续工作。

先绑定根内容色和目录标题，随后为编辑器提供渲染比对与首次滚动定位，保留已有活动行语法和附件行为。协议沿用既有请求及流式管线，模型目录复用地址校验和加密配置。验收包括隔离编译、构建、Lint、编辑器及网络合成回归。120 Hz 实际帧率与厂商服务在线结果需在对应环境体验验收。

## 实施结果

- 根内容和目录项目标题继承当前主题的 `onBackground`。
- 编辑器仅在首次挂载当前文档时读取并恢复滚动位置。高频位置存入活动保存状态，滚动时不使外层 Compose 编辑器失效。原生 View 开启嵌套滚动和 overscroll。Markdown 渲染对比文本、字体、文字色、明暗主题及附件排版输入。同一行内移动光标无需重设样式，跨行保留现有语法展开行为并复用已生成的 Span。文本同步、撤销、附件及 500 ms 保存沿用既有链路。
- Claude 显式请求支持型号的思考摘要，`thinking_delta` 进入现有思考胶囊。Gemini 通过其原生 SSE 和 `x-goog-api-key` 连接，区分思考、正文、正常终态和失败。协议和模型目录依据 [Claude 思考行为](https://platform.claude.com/docs/en/build-with-claude/thinking)、[Gemini API](https://ai.google.dev/api/generate-content) 和 [Gemini 模型列表](https://ai.google.dev/api/models)。
- 表单提供十一项预设和模型列表弹窗。按厂商使用对应目录形状与认证，Claude、Gemini 继续逐页读取。自定义兼容复用已保存的地址和模型，首次配置由用户填写。Ollama 默认 `127.0.0.1:11434/v1` 并支持无 Key 的 Android 环回，其他设备使用 HTTPS。参见 [Ollama 兼容接口](https://docs.ollama.com/api/openai-compatibility)。
- 沿用 Room 12、现有 Gradle 依赖、旧配置键及应用身份。现有 ChatGPT 订阅连接仍通过独立入口使用。

## 变更文件

生产 Kotlin 位于 `android/app/src/main/java/com/dspro/android/`。

- `ui/DshApp.kt`、`ui/notes/LiveMarkdownEditor.kt`、`ui/notes/ContinuousNoteEditor.kt`：主题绑定、原生滚动、阅读位置及 Markdown 渲染缓存。
- `data/ApiConfig.kt`、`data/ApiProtocol.kt`、`data/DeepSeekClient.kt`、`data/ApiModelCatalog.kt`、`data/ChatOptions.kt`：厂商默认值、原生协议、客户端请求、模型目录与展示名称。
- `AppContainer.kt`、`ui/ApiSettingsScreen.kt`、`ui/ChatModelPicker.kt`：实际连接与模型切换入口。
- `android/app/src/main/AndroidManifest.xml`、`android/app/src/main/res/xml/network_security_config.xml`：Android 环回网络配置。
- `android/app/src/androidTest/java/com/dspro/android/testing/RefinementChecks.kt`、`tools/regression/network021/ProtocolTest.kt`：原生编辑器与协议合成回归。
- `docs/product.md`、`docs/exec-plans/README.md`、本任务：产品范围、索引与交接。

## 验证

- 在离线新隔离副本运行 `GRADLE_USER_HOME=/tmp/bugu-quality-offline-gradle.KFL5Lm python3 tools/check.py baseline`，退出 0。JDK 21、SDK 35、Gradle 8.9，Debug 主包和测试包、Lint、工具自检及六组回归通过。Lint 0 错误、5 条既有警告，生成的 Room 12 schema 与原输入逐字节一致。报告与输入指纹位于 `.engineering/reports/20261119-234539-296092/`。
- 在同一隔离目录独立执行 `./gradlew compileDebugKotlin --offline --no-daemon`，退出 0。基线完成实际编译，单独调用复用对应产物。见 `.engineering/reports/delta-spec-20261119/compileDebugKotlin-final.log`。
- 网络合成回归覆盖 Claude 思考增量及签名忽略、Gemini 系统指令和引用角色、SSE 增量与终态、模型目录分页与认证、预设及无 Key 的 Ollama 环回地址边界。
- Android 15 专用合成模拟器上通过原生编辑器与附件回归。新增断言验证移动光标、滚动后复用已有 Span，主题变化重新生成，文本恢复到同一内容时重建已失效样式。前一候选在附件键盘删除后立即恢复原文时丢失样式，已加实际文本修改记录并通过原测试用例。
- 同源 APK 验证了明暗目录顶部标题、Gemini 预设和模型列表弹窗。合成 Ollama 模型目录只走 Android 环回，请求 `/v1/models` 后能点选并填入模型 ID。明暗截图与报告和两个设备回归结果均位于 `.engineering/reports/delta-spec-20261119/` 的 `android-ui-final`、`android-editor-final` 和 `android-attachments-final`。主包 SHA-256 为 `8e3feb8fd726d9ac9036010ac2ecc71049482f75329423ca9be104eb739a1f53`。

## 交接

120 Hz 真机帧率、真实中文输入法及厂商实际在线兼容性待体验验收。真实账号、凭据和数据未参与验证。当前任务释放共享目录写入，隔离构建、合成模拟器与专用 ADB 已退出。源文件变更、校验与可审查回退差异位于 `.engineering/reports/delta-spec-20261119/files.json` 和 `current-change.patch`。
