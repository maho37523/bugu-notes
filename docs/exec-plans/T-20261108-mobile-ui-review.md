# T-20261108：移动端创作与目录操作审查

日期：2026-11-08；状态：完成（审查报告；待用户决定修复范围）；负责人：本聊天 Codex。

## 范围与基线

用户调用 review，要求依据五张截图审查主页面繁杂、侧栏首页入口、Markdown/工具栏、返回与目录重复、新建一致性、项目居中及类似操作逻辑。只审查当前 Android 创作、目录、侧栏和关联编辑保存链；不实施修复或产品规范修改。

分支 codex/chatgpt-subscription-login；精确 HEAD 和既有差异保存于 `.engineering/reports/ui-review-20261108/starting-status.txt` 及后续验证报告。工作区有大量既有修改，本次全部保留。先读工程入口、工作流、质量矩阵、产品与 Markdown 边界，以及创作/精简/导航修复任务；现有任务均已注明释放相关写入。

占用仅本报告及任务索引新增一行；业务代码、共享测试均只读，隔离验证材料单独保存。本聊天为唯一集成人，不创建子代理。最小步骤：记录截图与源码对应；逐链核查；离线隔离回归及必要负例；按影响保存证据、限制与建议。回退仅删除本报告及索引对应行，保留其他改动。

## 结论与证据口径

截图展示的是创作页与目录页；截图安装包与当前源码是否完全同源未确认。本次审查当前磁盘完整实现，不限于最近三项导航修复的 diff。下列问题均在当前代码存在；不把它们全部归因为最近修复新增。未启动真实应用、读取真实数据或凭据，不安装、不在线、不提交、不推送。

确认六项可行动代码缺陷，均为 P2（正常操作会产生错误结果或中断流程，暂无本次证据证明持久数据丢失）；另列四组界面/产品改进。除 Markdown 解析负例外，行为结论来自当前生产代码调用链审查，尚未以触屏重放确认。

## 已确认代码缺陷（按影响排序）

### F1 [P2] 编辑器允许选中已归档祖先下的目录，随后无法保存和离开

- 位置：[NoteEditorScreen.kt](../../android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt) 440–445、193–198、240–252；[NotesRepository.kt](../../android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt) 94、332–347。
- 触发：A 下有 B，归档 A（B 自身 archivedAt 仍为空）；从其他位置编辑笔记，在位置菜单选择 B 后修改正文。
- 预期：位置菜单排除整棵归档子树，或在改变位置前给出明确反馈并保持原位置。
- 实际：菜单仅检查 B 自身 archivedAt，仍可选择 B；保存校验沿祖先发现 A 归档而抛错。自动保存只显示“保存失败”，导航保护也拒绝离开；必须手工改回有效目录。该链会使本轮输入暂时留在内存，不能认作已落盘。
- 建议：位置候选与 Repository 使用一致的有效归档判定，提供完整路径与具体保存失败原因；补父目录归档后编辑器选址用例。

### F2 [P2] “新建子文件夹”丢弃菜单所在目录，可能拒绝创建

- 位置：[LibraryScreen.kt](../../android/app/src/main/java/com/dspro/android/ui/LibraryScreen.kt) 187、240；[DshApp.kt](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 1448、2235。
- 触发：当前选择根目录或 X，打开另一个目录 Y 的更多菜单，点“新建子文件夹”。
- 预期：弹窗父目录为 Y，并能创建于 Y 下。
- 实际：行菜单先调用 onFolder(Y)，再调用 onNewFolder(Y)；上层包装却是 `{ onNewFolder(folderId) }`，丢弃 Y，使用本次组合闭包捕获的旧 folderId。父目录弹窗可显示旧位置；状态切换后，DshApp 的位置一致性检查会提示“工作区已改变，请重新选择新建位置”，阻止创建。若状态变化不同步，也有旧位置被使用的风险，尚未设备复现具体时序。
- 建议：直接透传菜单参数；弹窗捕获显式目标范围，不把“必须仍然是当前选择”当作菜单父目录有效性校验。

### F3 [P2] 回收站正文点击执行“取消归档”，与恢复菜单不一致

- 位置：[LibraryScreen.kt](../../android/app/src/main/java/com/dspro/android/ui/LibraryScreen.kt) 154、157、250–253；[DshApp.kt](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 1284–1305。
- 触发：在回收站点击笔记或对话条目正文，而不是更多菜单中的“恢复”。
- 预期：明确的只读查看，或与界面约定一致的恢复操作。
- 实际：所有非 Library 区域的点击都派发 Unarchive，回收站也是如此。它只清除 archivedAt，不清除 deletedAt，并显示“已取消归档”；条目仍在回收站。如果删除前有归档状态，还会意外清除该状态。更多菜单的 Restore 才是真正恢复。
- 建议：按 Library/Archive/Trash 三种区域分别定义条目点击，避免查看动作暗中修改归档状态。补“已归档后删除”的组合状态用例。

### F4 [P2] 删除最近编辑笔记后，创作入口仍恢复失效 ID

- 位置：[DshApp.kt](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 736、1285–1287、1318、1358；[NoteEditorScreen.kt](../../android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt) 142–153、482–484。
- 触发：从目录打开已有笔记 N，回到目录，将 N 移入回收站并永久删除，再回目录点“创作”或“编辑”。
- 预期：检测 N 已不存在，创建空白编辑页或提示后回到目录。
- 实际：creationNoteId 仍为 N，openCreationEditor 不查询存在性；编辑器 getNote 返回 null 后没有缺失状态，只一直显示“加载中…”。普通移入回收站/归档后也没有有效性检查，getNote 可读到这些记录，导致从创作入口再次编辑非活动笔记。
- 建议：恢复创作时验证存在性、删除/归档状态及范围；相关内容操作同步使缓存失效，加载失败显示可恢复状态。

### F5 [P2] 从侧栏离开对话后，返回创作可能错误切到编辑

- 位置：[DshApp.kt](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 185、721–731、1255–1256、1358。
- 触发：初始默认编辑，切换“对话”，直接从侧栏进入目录或全局设置，再到目录点“创作”。
- 预期：恢复离开前的对话模式，和直接点顶部“目录”保持一致。
- 实际：只有 leaveChatForLibrary 更新 creationWasChat；侧栏 selectWorkspaceItem 不记录模式，且先清空 editingNoteId。creationWasChat 可能仍为默认 false，返回创作会进入编辑。现有 navigation_contract 七项通过只检查指定接线字符串，没有覆盖此分支。
- 建议：集中保存离开创作时的模式及返回来源，覆盖侧栏、系统返回、设置和目录入口。

### F6 [P2] 段落内的合法 Markdown 分隔线被吞成普通文字

- 位置：[MarkdownParser.kt](../../android/app/src/main/java/com/dspro/android/ui/MarkdownParser.kt) 87、121–136。
- 合成输入：`alpha\n***\nbeta`。
- 预期：段落 alpha、分隔线、段落 beta；分隔线在现有 Markdown 支持清单内。
- 实际：当前生产解析器返回单个 `Paragraph(text=alpha *** beta)`。前后增加空行后才返回 Rule。段落扫描循环没有在分隔线处停止，独立分隔线识别分支因此无法执行。
- 证据：复制当前生产解析器到隔离目录，以已有 Kotlin 2.0.21/JDK21 实际编译执行；结果保存在 `.engineering/reports/ui-review-20261108/parser-probe.log`，探针源码同目录 `ReviewProbe.kt`。此为本次新执行负例，不是旧回归结果。
- 建议：补齐块级边界及无空行输入，避免仅以“两侧空行”的样例判断分隔线支持。

## 用户四项反馈的核对及改进项

### U1 创作页密度、侧栏与重复导航

截图 1–3 对应 [DshApp.kt](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 1368–1380 与 [NoteEditorScreen.kt](../../android/app/src/main/java/com/dspro/android/ui/notes/NoteEditorScreen.kt) 343、405–469：全局导航、编辑状态操作、标题、项目/目录/标签/附件/预览连续常驻。密度反馈成立，如何收纳属于体验取舍。当前 [Sidebar.kt](../../android/app/src/main/java/com/dspro/android/ui/Sidebar.kt) 75–81 无创作/主页入口；需要绕目录页“创作”返回。编辑器返回与顶部“目录”均去 Library，确实重复；目录按钮额外记录模式，返回按钮没有，见 F5 的同类状态遗漏。

建议形成明确导航约定：创作、目录、侧栏各自承担什么；保留单一明确的目录入口，侧栏提供直接返回创作。此处仅建议，不改变产品需求或实施授权。

### U2 工具栏箭头与 Markdown 范围

截图 1 底部“→”在 [ContinuousNoteEditor.kt](../../android/app/src/main/java/com/dspro/android/ui/notes/ContinuousNoteEditor.kt) 220–234 是“增加缩进”，不是提交或下一步。后面还有取消缩进、删除线、任务列表、引用、代码、链接、双链、查找替换，全部在无文字提示的横向滚动行内；截图不能证明后面没有工具。元数据栏的“正文预览”也被挤到横向可视区域外。缺少溢出提示和清晰工具名称是可确认的发现性问题。

indentLines（同文件 499–520）添加两个空格；有 IME composition 时直接返回原值。现有回归包含缩进往返，本次回归也须以实际结果为准；“箭头完全不能运转”的真机现象尚未复现，不能直接归因为未接线。可能涉及组合输入、焦点/选区及两个空格视觉不明显，列为待专项验证。

Markdown 并非完整 CommonMark/GFM；以 [现有清单](../markdown-support.md) 区分已承诺与未覆盖。编辑显示采用逐行样式，正文预览另走块解析，不等于编辑态具备同等表格/图片等渲染。当前生产解析探针还确认单列表格退化为段落、空标题 `#` 退化为段落；先作为支持边界补充，未擅自扩展为完整规范合规审计。F6 是已声明分隔线能力内的明确错误。

### U3 两处新建不只外观不同，保存范围也不同

截图 3 的“＋”与截图 4 的“新建…”确为两套独立菜单：前者 [DshApp.kt](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 1374–1377 只有笔记/对话；后者 [LibraryScreen.kt](../../android/app/src/main/java/com/dspro/android/ui/LibraryScreen.kt) 169–175 还包含文件夹。

更深层差异：创作新建通过 defaultDestination 使用全局偏好中的默认项目/目录（DshApp 700–755），目录新建使用当前 activeProjectId/libraryFolderId（1439–1448、693–698）。例如用户正在项目 B，默认位置为 A，从创作“＋”新建仍可能保存到 A；这与既有“主界面默认位置”设计有关，不能直接判为写错项目，但应在创建前清晰显示目标。建议按用户反馈统一“＋”交互样式，同时明确两处目标范围规则，保留目录页创建文件夹能力。

### U4 项目按钮只在剩余空间居中

截图 5 对应 [DshApp.kt](../../android/app/src/main/java/com/dspro/android/ui/DshApp.kt) 1357–1365：左侧有侧栏按钮和“创作”，右侧只有搜索，项目放在 weight(1f) 的 Box 内居中。它居中的是扣除不对称两侧后的剩余区域，不是整条屏幕，所以向右偏移；此布局原因可静态确认，具体像素偏移未作本次设备测量。建议整栏居中并为两侧动作预留对称空间，覆盖长项目名和放大字体。

## 实际验证与限制

- 源码基线：`56e10de3e9eb2bf25187d692ea23e65c946b4830` 加开工既有未提交修改；精确输入见 `.engineering/reports/20261108-145149-968806/inputs.json`。本次报告后续补写不改变已验证的业务源码。
- 首次 `python3 tools/check.py quick`：通过，67 文档、454 本地链接、25 资产；最终新增报告后再次通过。`git diff --check`：通过。
- 首次 baseline 在沙箱内因已有 Gradle 缓存锁无写权限停止，构建未执行成功、六类回归未运行；报告 `.engineering/reports/20261108-145116-611900/summary.json`。该次属于环境权限受阻，不是产品编译缺陷。
- 经工具权限核准后重新执行 `python3 tools/check.py baseline`：退出 0；工程工具自检、隔离 `assembleDebug` / `assembleDebugAndroidTest` / `lintDebug`、migration、lifecycle、editor、network、zip、legacy_migration 全部通过；报告 `.engineering/reports/20261108-145149-968806/summary.json`。JDK21、SDK35、已有离线 Gradle 缓存；隔离目录 `/private/var/folders/yx/j5kr4x4x6pgdh00c0kgrjbmr0000gn/T/bugu-baseline-dfee27er`。
- `python3 tools/regression/navigation_contract.py`：退出 0，七项静态接线检查通过；其局限见 F5，不能代替操作路径覆盖。
- 当前生产 MarkdownParser 隔离编译探针：退出 0；无空行分隔线识别失败、加空行对照识别成功，结果全文保存在本报告 F6。运行成功代表探针执行成功，不代表负例的产品行为通过。
- 保护核对：开工记录的 Android Kotlin / tools Python 文件共 71 项 SHA-256 全部保持一致，结果 `.engineering/reports/ui-review-20261108/source-protection-result.json`。本次只修改本报告与任务索引；原始未提交差异全部保留。
- 未执行：真机/AVD触屏、中文IME、横向工具滚动/焦点、长项目名/字体缩放视觉、在线模型、真实历史资料；截图 APK 与源码同源性未确认。没有依据声称全部设备体验通过。

## 交接

本报告是审查交付，不是修复或新功能实施。建议优先处理 F1–F4（保存、目录目标、回收站与失效笔记），然后补 F5 导航分支和 F6 Markdown 边界；U1–U4 作为可审查的交互改进范围另行确认。后续明确要求修复时按 bugfix 核对范围，有意改变产品能力按 feature/intake 流程；不根据本报告自动修改产品或安装。

用户需要决定下一轮修复与界面调整范围；现有数据、附件、迁移、备份和网络协议均未修改。本聊天结束后停止报告和索引写入，所有检查子进程已结束，没有启动应用或模拟器，也无提交、推送或发布。回退仅本报告及索引对应行；不得覆盖既有差异。
