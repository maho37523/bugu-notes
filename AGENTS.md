# 素笺工程规范

## 1. 项目定位与技术底座

- 素笺是本地优先的原生 Android 笔记、对话与项目工作区。生产应用位于 `android/`（`com.dspro.android`）；`prototype/` 为独立 Web 演示。
- 工具链：Gradle 8.9、AGP 8.7.3、Kotlin/Compose 2.0.21、KSP 2.0.21-1.0.28；JDK 21 构建，Java/Kotlin 17，minSdk 26，compileSdk/targetSdk 35。
- 栈：Jetpack Compose、Material 3、Room 2.6.1、Coroutines/Flow、原生 Android SDK；数据库 `dsh_notes.db`，schema 以仓库导出为准。
- 禁止未经授权的新增重型第三方依赖；功能地图见 [ARCHITECTURE.md](ARCHITECTURE.md#feature-map)。

## 2. 核心架构地图

路径相对于 `android/app/src/main/java/com/dspro/android/`。

| 职责 | 入口 |
| --- | --- |
| 应用编排 | `AppContainer.kt`、`ui/DshApp.kt` |
| 本地数据 | `data/notes/`（Room、迁移、附件、业务 ZIP） |
| AI 连接 | `data/UnifiedAiConnection.kt`、`DeepSeekClient.kt`、`data/chatgpt/` |
| 黑洞与捕获 | `ai/ChaosEngineService.kt`、`data/notes/BlackHoleCapture.kt`、`media/VideoDistiller.kt` |
| 编辑器 | `ui/notes/NoteEditorScreen.kt`、`ContinuousNoteEditor.kt`、`LiveMarkdownEditor.kt` |

## 3. 代码与 UI 红线

- Room：保留完整迁移链与 `exportSchema = true`；禁止 `fallbackToDestructiveMigration` 与破坏性重建。
- 凭据与备份：不追踪 `.engineering/`、密钥库与 `local.properties`；业务 ZIP 排除 API 凭据。
- 纸张主题在浅/深色下保持语义色对比度；保留原始 Markdown、IME 组合输入、撤销与自动保存。
- WebView 生命周期在主线程；网络与媒体解码在后台并按生命周期取消。
- 快脑与提纯请求须用户授权，遵守既有 Token/图像预算（见历史任务与 `docs/quality.md`）。
- **禁止借口型注释**：不用注释为绕过架构或临时 workaround 辩护；修根因或改 API。
- **改新轨必拔旧轨**：同一波次清理被替换的平行实现与临时补丁。
- **产品命名**：未经明确产品决策，不得擅自替换已确定的用户可见功能名称；`tools/check.py` 的 `LEGACY_UI_TERMS` 用于拦截「案头」等退役用语回流主源码与 `strings.xml`。

## 4. 交付与构建门禁

- 开工阅读 [current-state](docs/current-state.md)、[ARCHITECTURE.md](ARCHITECTURE.md)、[product](docs/product.md)、[exec-plans](docs/exec-plans/README.md)、[quality](docs/quality.md)。
- 开工核对 Git 差异并运行 `python3 tools/check.py quick` 或 `bash tools/dev_verify.sh quick`（含棘轮门禁；不代表完整交付）。
- **唯一正式交付（本机同源）**：`bash tools/dev_verify.sh check`（离线缓存可用时加 `--offline`），含 JVM 测试、Lint、六项核心回归与导航/UI 契约。隔离副本发布基线：`python3 tools/check.py baseline`。
- `tools/check_baseline.json` 仅能通过 `python3 tools/check.py quick --ratchet` 向下收紧，禁止自动放宽。
- 未经授权禁止 reset/clean 全量暂存/提交/推送/改全局 Git 配置。
- 真机安装与 logcat：`bash tools/dev_verify.sh install` / `logcat dump`（需明确授权）。
- 用中文说明变更、验证结果、行为影响与待决项；历史记录只作查证。
