# 本地回归检查

当前目标：Android 0.6.3 / versionCode 21、Room schema 11、业务 ZIP version 1。目录名保留历史，不代表只测对应旧版。新会话以 [质量规则](../../docs/quality.md) 与 [整改实施记录](../../docs/exec-plans/T-20261116-quality-closure-implementation.md) 为准。

由 Codex 在项目根运行 `python3 tools/check.py baseline`：使用全新隔离副本，先构建同一源码再运行当前六项套件，不混用原目录旧生成类。单独命令仅在明确的同源隔离副本执行。

| 命令 | 覆盖与边界 |
| --- | --- |
| `python3 tools/regression/migration019.py` | 真实 6→8 SQL 与新生成 schema 对比，验证列/索引、旧笔记/消息/草稿及来源默认值；旧表是合成重建 |
| `python3 android/tools/regression/test_room_migration_v6.py` | 合成 v5 表执行历史 5→8 SQL、默认值和草稿删除；已修复 schema 8 重复列夹具问题 |
| `bash tools/regression/lifecycle019/run.sh` | 生产 Repository/DAO SQL/实体/上下文/BackupService + 真实 SQLite JDBC/适配器；草稿、首发失败回滚、项目范围、搜索、归档/删除/恢复、合成 v8/7/6 备份、附件路径以及恢复中途失败回滚 |
| `bash tools/regression/editor018/run.sh` | 当前编译编辑器/Markdown 类：原文往返、选区、撤销重做、列表/代码/中文/Unicode/查找替换和 4,000 段落 |
| `bash tools/regression/network021/run.sh` | 离线配置迁移/供应商隔离、请求体、SSE、搜索与来源夹具；不调用真实 API |
| `python3 android/tools/regression/test_backup_zip_codec.py` | 生产 Java ZIP Codec：往返、错误路径、重复条目与大小限制 |

`lifecycle019` 从生产迁移构造合成 1—10 起点并验证到 11 的完整链，另有旧 ZIP 6—11 兼容和中途故障回滚场景。JVM runner 需要现有 JDK 21 和 Gradle 缓存（支持 `GRADLE_USER_HOME`）；部分套件读取同次构建生成类/schema。合成旧库和 JDBC 适配器用于定向检查，真实历史文件及设备环境需单独验收。

`backup018/`、`migration018.py` 是历史 v0.1.8 套件，原样保留，不纳入当前六项通过数。测试夹具不打包到 APK，不读真实 Key 或笔记。

## 隔离 Android 启动与覆盖升级

新增 `android_startup.py` 直接安装并启动 APK，覆盖 Compose 首页渲染、异步 Room 打开、新安装、schema 8 合成资料覆盖升级、内容保留与多次冷启动。必须使用全新、名称以 `BuguSmoke` 开头的可丢弃 AVD；脚本校验 emulator 序号、AVD 名称及虚拟设备属性，默认拒绝已有应用数据。`--reset-synthetic` 只允许清理该专用 AVD 的合成应用。绝不对手机运行，也不复制既有 AVD 数据。

```sh
python3 tools/regression/android_startup.py --adb /Users/cris/Library/Android/sdk/platform-tools/adb --serial emulator-5582 --avd BuguSmoke17 --apk /absolute/candidate.apk --previous /absolute/schema8.apk --report /absolute/new-report-directory
```

报告保存 APK 哈希、Android/API/页大小、启动结果、崩溃缓冲、UI XML、截图与合成资料断言。该检查独立于 `baseline`，不会在离线入口自动启动模拟器；模拟器工具及系统镜像需已具备或单独获准下载。本机模拟器通过不能证明真实 OPPO、真实历史数据、中文 IME 或在线 API 通过。

启动回归可加 `--dangling-draft-folder`，在 schema 8 专用合成库创建全局/项目/孤立项目草稿的已删除目录引用，覆盖此次真机异常。验证升级成功、引用变 null、草稿正文/引用/附件 JSON 与附件文件保留；非当前项目时间戳逐值保留。全局当前草稿有既有启动自动保存行为，不把其 updatedAt 更新误判为迁移篡改；纯迁移全部字段与时间戳由 lifecycle019 精确比较。严格 ZIP/v9 校验及异常事务回滚仍保留。

## ChatGPT 订阅与 Android 回调

`bash tools/regression/chatgpt/run.sh` 从当前同源编译类及生产源码执行纯 JVM 回归，已纳入 network021。测试使用运行时生成的临时 RSA 密钥和合成令牌、实际本机 loopback HTTP，不请求真实 OpenAI 服务。另有存储 fixture 验证新偏好文件与旧 API 配置隔离、写入失败原子性和损坏/Keystore 故障闭锁；这类替身不声称完成真实设备加密验证。

实际 Android 回调和加密存储检查使用框架自定义 Instrumentation，无额外依赖。先在同源隔离副本构建 `:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug`，仅在已安装该主 APK 的可丢弃 `BuguSmoke*` AVD 上运行：

```sh
python3 tools/regression/chatgpt/android_callback.py --adb /Users/cris/Library/Android/sdk/platform-tools/adb --serial emulator-5582 --avd BuguSmoke17 --test-apk /absolute/app-debug-androidTest.apk --report /absolute/new-report
```

脚本核对 emulator 序号、AVD 名称及 qemu 属性，运行器核对 ranchu/goldfish 和合成标记；只写随机合成凭据，拒绝已有账号，验证密文文件不含合成令牌明文并恢复空账号状态。报告不输出凭据。它不打开真实 OAuth，不读取本机 Codex 登录，也不发推理。Android 17 默认 `am instrument -w` 会只输出 stream 文本，脚本采用 `-r` 原始结果码；第一轮包装器误报失败的原始 PASS 记录保留，不作为产品失败。

## 创作工作区的隔离 UI 与文件回归

先在同一BuguSmoke合成AVD对最终同哈希主APK运行 `android_startup.py --creation-home --expected-schema 10 --previous /absolute/schema8.apk --dangling-draft-folder`，它创建下列UI脚本要求的A/B项目、Shared synthetic folder与测试笔记。已有测试应用只能在核实该专用AVD均为合成数据后加 `--reset-synthetic`。

```sh
python3 tools/regression/creation_ui.py --adb /Users/cris/Library/Android/sdk/platform-tools/adb --serial emulator-5584 --avd BuguSmoke35 --report /absolute/new-ui-report
python3 tools/regression/chatgpt/android_callback.py --adb /Users/cris/Library/Android/sdk/platform-tools/adb --serial emulator-5584 --avd BuguSmoke35 --test-apk /absolute/app-debug-androidTest.apk --workspace-data --report /absolute/new-file-report
```

UI脚本只操作合成编辑内容、正式/恢复版本、默认位置/启动/长按设置、目录树与暗色品牌；不发送消息、不刷新外部模型目录、不引入账号。每步保存XML/PNG与summary。文件测试使用真实Android ContentResolver/FileProvider和临时in-memory Room，校验复制导入、单篇附件ZIP、备份恢复/历史/源文件不变。全部结果只对应隔离AVD与合成资料，不能代替真实IME、在线模型和用户数据验收。

## v0.6.2 连续编辑与导航

原生框架门槛通过 `python3 tools/regression/chatgpt/android_callback.py --adb <已有adb> --serial emulator-<端口> --avd BuguSmokeV062<名称> --refinement-ui --test-apk <同源测试APK> --report <新报告目录>` 执行。实际界面使用 `python3 tools/regression/refinement_ui.py --adb <已有adb> --serial emulator-<端口> --avd BuguSmokeV062<名称> --seed-synthetic --report <新报告目录>`，仅可丢弃合成设备；`--resume-search` 供诊断续跑，不能替代全量通过。启动器新增 `--refinement-home` 不改变旧首页分支。详情、精确输入及未覆盖项见 [v0.6.2记录](../../docs/exec-plans/T-20261108-v062-implementation.md)。

### 质量整改 W1

`lifecycle019` 新增 `AttachmentCapacityChecks.kt`，使用生产归档投影与 Repository 检查 25 MiB/100 MiB/文件数量/manifest、共享去重、字节哈希往返、保全与比较更新失败；有界流检查覆盖未知长度、阻塞取消、Unicode 边界和操作代次。旧 v6 检查继续保留删除事务/悬空草稿保护；会话不存在改为明确保存失败，由实际 Kotlin 回归验证。

`android_callback.py --workspace-data` 继续只允许 BuguSmoke 合成 AVD，并增加真实 ContentResolver、内存 Room 的聊天附件提取、失效操作、并发等待/取消、数据库插入故障与备份检查。它不覆盖全部真实导航、系统通知、旋转或中文 IME；完整验收分母见 [实施记录](../../docs/exec-plans/T-20261116-quality-closure-implementation.md)。

### 质量整改界面及后台回归

仅在可丢弃、只有合成资料的 Android 15 BuguSmoke AVD 上运行。指定经校验的主 APK 及新的报告目录。脚本会安装该 APK、置为离线并写入固定夹具，记录 UI 树、截图、通过步骤与安装哈希：

```sh
python3 tools/regression/quality_closure_ui.py --adb "$ANDROID_HOME/platform-tools/adb" --serial emulator-5582 --avd BuguSmokeInteraction35 --seed-synthetic --apk /absolute/candidate.apk --report /absolute/new-report-directory
```

用 `--versions-only` 单独检查手动保存、改名与恢复：在合成记录上注入写入失败，解除故障后核对重试、原文与检查点。

`android_callback.py --background-features --synthetic-tls <fixture.p12>` 需要同源测试 APK、预置合成证书及专用 AVD。夹具用 JDK `keytool` 创建临时 PKCS12，别名 `loopback`、密码 `syntheticFixtureOnly`，证书 SAN 仅 `IP:127.0.0.1`。测试保留平台默认的证书与主机名拒绝检查，只在正向环回阶段给测试进程配置信任。测试展开 Android 通知栏并实际点按生成完成与笔记提醒，核对目标与对话的返回现场。实际输入法、TalkBack、完整设备矩阵和在线任务另行验收。
