# 界面状态与阅读体验验证

2026-12-01 从 `ab77f03` 建立 `codex/ami-ui-continuity`。验证使用合成音乐、对话和 SAF 请求。仪器测试安装在独立 API 36 arm64 模拟器，启用宿主 GPU 渲染。候选为 Debug 包 `com.longzhousz.ami`，版本 `0.4.4 / 52`。AssistantTest 交付由集成阶段统一处理。

Gradle Wrapper 使用 JDK 21、Gradle 9.6.0 和 API 37 平台。`spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug` 和 `assembleDebugAndroidTest` 全部通过。JVM 共 245 项，其中页面投影 7 项、会话持有者 24 项、阅读位置 3 项、设置返回值 3 项。

## 回归范围

12 项定向仪器测试通过。随后完整复跑助手体验、自定义播放器、系统工具、自定义曲库、快速交互、Bridge 取消和 SAF 歌单确认等 31 项，全部通过。此前软件渲染下两次仪器进程启动超时，切换宿主 GPU 后重新启动并执行。

| 验收项 | 已验证 |
| --- | --- |
| A1 播放器投影 | 仪器测试用同一布局对照 `inspect_page.instances` 与 Compose 行的 ID 和顺序。隐藏唯一歌词来源且只保留切换键时，控件行收起。JVM 覆盖最终歌词索引、旧项占位、编辑集合和选择失效。 |
| A2 设置返回 | 从专辑、播放器、设置子页进入账号，再走顶部或系统返回。覆盖内层对话框、当前曲目清除、详情控件移除，以及通过 `StateRestorationTester` 恢复 Compose 保存状态。真实进程回收后返回原专辑和播放器两条路径均已通过，见下文。 |
| A3 阅读 | 贴底跟随追加，向上时接收两条相同文字后仍保持同一消息，偏移误差在 1 像素内。面板复开和 Compose 保存状态恢复后保留锚点。JVM 覆盖裁剪及账号失效，仪器测试核对 QQ 候选传递的消息 ID、批次和序号。 |
| A4 待确认 | 独立 SAF 夹具覆盖连续两轮发现、领取、拒绝、重复确认、外部取消和授权失效。虚拟时钟覆盖扫描和提交时过期。补充的 3 项 Bridge 仪器测试通过，其中端到端用例从已打开的 Agent 对话框拒绝第一条请求，在后台写入第二条并回到前台确认，两次都核对 SAF 终态和界面行消失。源码核对设置只收集 `bridgePending`，应用前台保留三秒目录扫描。 |
| A5 可达性 | 横屏、系统字体 200% 下复跑助手面板控件间距、阅读锚点和播放器账号设置返回，共 3 项通过。常规套件覆盖浅深主题，以及 280 dp、1.5 倍字号下的播放器控制。 |

## 集成边界

操作路由任务可能同时修改 `AgentBridge` 派发、`ExperienceRuntime` 与模型回执。合入时保留 Bridge 的快照发布和领取边界、助手消息 ID 与候选校验。队列任务合入后复跑账号设置返回并核对当前歌曲判断。

初验将静置调用计数、实际进程恢复、TalkBack 播报及真机帧时序交给集成阶段。后续结果见下文。性能比较使用同设备、同刷新率、同优化配置和相同夹具，详见 [实施计划](implement.md#性能与交付证据)。

## 集成复跑

`0.5.11-test / 69` 复跑 24 项界面用例，通过旧消息追加、面板重开、保存状态恢复、播放投影、返回和队列等场景。Bridge 待确认的三项用例与双入口播放同组通过。横屏、200% 字号下重复通过阅读锚点、助手面板和播放器返回三项。优化包启用 TalkBack 后核对触摸探索、设置入口的无障碍焦点和激活，以及账号和助手标签。

设置界面直接订阅 `bridgePending`。默认关闭外部调用时，Agent 设置对话框前台静置 61.04 秒，同一 Debug 进程的完整 ART 跟踪中 `AgentBridge.requestInfo` 调用为零。设置导航的实际进程重建见下文。TalkBack 完整播报及真机帧时序继续跟踪。[五分支验收](../12-01-ami-architecture-optimization/verification.md)

## 2026-12-02 账号快捷设置的进程重建

在播放器原生编辑交付提交 `0457544` 上合入合成测试夹具，候选为 `7b8566d`。专用 API 36 AVD `ami-ai-native-qa` 的新临时用户只含一张本地专辑和一首暂停的合成歌曲。每次从来源打开助手，Debug 夹具向当次助手会话提交固定的 `open_native/login`，收到生产工具回执 `system_navigation_requested` 后才向宿主回传结果码 1。测试使用真实的 MainActivity、账号设置页和系统返回。

| 代码及来源 | 回收前后任务号 | 已退出 PID → 新 PID | 恢复账号页后按一次系统返回 |
| --- | --- | --- | --- |
| 修复前 · 专辑 | 1100004 → 1100004 | 13653 → 15295 | 落到曲库首页，缺少原专辑曲目操作 |
| 修复前 · 播放器 | 1200004 → 1200004 | 18291 → 19647 | 落到曲库首页，原曲仍显示在迷你播放器 |
| 修复后 · 专辑 | 1100004 → 1100004 | 8612 → 10085 | 回到“未知专辑”，可操作原曲 `AMI recovery fixture` |
| 修复后 · 播放器 | 1100004 → 1100004 | 10085 → 10609 | 回到同一曲目的全屏播放器，可收起及打开队列 |

四次快捷回执均为 1。宿主按 Home 后从系统活动记录确认原 Activity 已保存状态并进入 STOPPED，按临时用户调用 `am kill`，观察旧 PID 消失后用 `am task focus` 调回原任务。修复后的两条路径连续运行，种子进程已在启动 MainActivity 前退出。每次返回后再打开、关闭助手，均停留在原来源。

另用新建临时用户复跑专辑路径。在账号快捷页将设备方向从竖屏切为横屏再切回，UIAutomator 的方向依次为 0、1、0，截图尺寸依次为 1080×2400、2400×1080、1080×2400，三次均处于任务 1400004 的账号页。随后回收 PID 17989，同一任务以新 PID 19779 重建。一次系统返回回到原专辑，再开助手未重放账号跳转。该轮的独立报告与截图在 `artifacts/settings-shortcut-acceptance/rotated-album/`。

诊断时，新进程已恢复专辑键，账号页的迷你播放器也已显示歌曲，但返回处理器仍使用首次组合时的空专辑索引和空曲目。`416f899` 在应用导航和设置分区两层改用随组合状态更新的回调，系统返回与顶部返回共享同一个处理器。单独替换可见账号页的回调后，原分区处理器仍调用初始版本，新增的仪器用例记录了该失败。

复跑时在指定 AVD 安装本提交的 Debug 和 DebugAndroidTest，然后运行 `python3 qa/settings_task_recovery.py --serial emulator-5580`。主机报告保存任务号、两个 PID、回执、来源和临时用户清理结果。两条路径的修复前后报告及截图保存在主仓库的 `artifacts/settings-shortcut-acceptance/{before-album,before-player,after}/`。Debug 包为 `com.longzhousz.ami`，版本 `0.4.4 / 52`。本次使用模拟器直接回收后台进程，未连接真实账号或执行真机内存压力测试。

仓库 Wrapper 以 JDK 21、单 worker 通过 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug` 和 `assembleDebugAndroidTest`。JVM 287/287，Lint 0 错误、92 警告。修复后的三个仪器测试类共 34/34 通过，其中 `AmiExperienceFlowTest` 28 项、`ExperienceSystemToolsTest` 2 项、`NativePlayerSelectionTest` 4 项，每项均返回完成状态 0。新增用例验证可见账号页在回调更新后，系统和顶部返回均使用最新回调。主机两条进程死亡路径单独计数。

修复前的一次附加诊断在临时用户清理时遇到宿主模拟器进程崩溃。原专用 AVD 冷启动后完成修复验证。该诊断轮次未计入通过数。生产改动只涉及 `AmiApp.kt` 和 `SettingsScreen.kt`。71 号 AssistantTest 沿用已交付的包。本轮未构建或发布新版 AssistantTest。
