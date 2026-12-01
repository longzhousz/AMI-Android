# 代码证据与复用判断

基线为 `14f1a81`。下表按读取到的源码记录待验证的问题。使用此文件的窗口若已跟进后续提交，应重新核对所指符号。

| 位置 | 已观察到的具体行为 | 尚待回答的问题 |
| --- | --- | --- |
| [ExperienceRuntime](../../../../app/src/main/java/com/longzhousz/ami/ExperienceRuntime.kt)、[HarnessKernel](../../../../app/src/main/java/com/longzhousz/ami/core/harness/HarnessKernel.kt) | 上下文和工具入口都请求目录，原生操作查找也可能遍历能力。工具定义本身已经按轮准备 | 单轮哪段重复验证会产生可测开销？哪些检查属于执行即时权限，必须保留？ |
| [AgentPlaybackHarness](../../../../app/src/main/java/com/longzhousz/ami/data/AgentPlaybackHarness.kt)、[AgentActions](../../../../app/src/main/java/com/longzhousz/ami/data/AgentActions.kt) | 部分原生播放动作在助手与 Bridge 的内部交界处做字符串和 JSON 翻译 | 可否各在入口只解码一次，让零基索引与展示序号保持各自约定？ |
| [LibraryRepository](../../../../app/src/main/java/com/longzhousz/ami/data/LibraryRepository.kt)、[LocalHarnessProvider](../../../../app/src/main/java/com/longzhousz/ami/data/LocalHarnessProvider.kt) | 收藏显式设值与切换采取不同的同步范围。本地队列最终逐项复核 URI | 哪些并发交错会使持久态和可见态分歧？混合根和单文档授权可安全共享多少次系统调用？ |
| [OnlineStateHolder](../../../../app/src/main/java/com/longzhousz/ami/OnlineStateHolder.kt)、[PlaybackStateHolder](../../../../app/src/main/java/com/longzhousz/ami/PlaybackStateHolder.kt)、[PlaybackStore](../../../../app/src/main/java/com/longzhousz/ami/data/PlaybackStore.kt) | 元数据、播放器命令与 SQLite 检查点独立发生，act 没有向调用者转交 tryAction 的返回值 | 拒绝时上一份检查点能否完整冷读？已有恢复逻辑能否覆盖全部中断窗口？ |
| [ExperiencePageProjection](../../../../app/src/main/java/com/longzhousz/ami/core/experience/ExperiencePageProjection.kt)、[ExperiencePlayerLayout](../../../../app/src/main/java/com/longzhousz/ami/ui/ExperiencePlayerLayout.kt) | 当只剩歌词切换时，一侧查询所有自定义组件中的歌词，另一侧查询来源过滤后的歌词 | 隐藏唯一歌词来源后用户和 inspect_page 所见组件有无分歧？ |
| [ExperienceAssistant](../../../../app/src/main/java/com/longzhousz/ami/ui/ExperienceAssistant.kt)、[SettingsScreen](../../../../app/src/main/java/com/longzhousz/ami/ui/SettingsScreen.kt) | 收到最新消息后请求滚到末项。Bridge 设置对话框可见时每秒刷新待确认列表 | 收回执时能否保住旧消息锚点？撤权、过期和领取后能否通过状态更新准时刷新 UI？ |

## 上游资料如何用于决策

- Promptfoo 的脚本提供者可以消费外部运行器的输出。AMI 已把原生仪器接在这个入口，并对固定 JSON 汇总做断言。扩展 Kotlin 证据的字段即可继续使用原来的评测入口。依赖版本与运行方法在实现时按仓库实际工具链核对。[官方脚本提供者](https://www.promptfoo.dev/docs/providers/custom-script/) · [仓库配置](../../../../qa/assistant-harness/promptfooconfig.yaml)
- AndroidX Macrobenchmark 提供启动与帧指标，Perfetto 可看跨线程时间线。现有脚本能回答帧结果时优先使用它。需要定位主线程卡在哪次授权检查时，再为合成场景加窄范围 trace。项目是否需要引入额外 benchmark 测试目标，由 A 的采样结果决定。[AndroidX 指标](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics) · [Perfetto](https://perfetto.dev/docs/)
- Compose 文档的稳定项键、延迟读取与昂贵计算处理，对应 E 的消息列表和播放器投影。Media3 的事件回调给 D 提供观察点，但真正可恢复还需从磁盘新建读者验证。[Compose 性能](https://developer.android.com/develop/ui/compose/performance/bestpractices) · [Media3 播放器事件](https://developer.android.com/media/media3/exoplayer/listening-to-player-events)
- SQLite 的 EXPLAIN QUERY PLAN 可检查索引和扫描。输出格式可能随版本变动。验证用实际查询、调用次数和执行成本，避免把文本树的具体格式写成永久测试契约。[SQLite 查询计划](https://www.sqlite.org/eqp.html)

## 面向后续功能的验证样例

| 用户想做的事 | 复用的基础 | 怎样知道这项功能值得独立立项 |
| --- | --- | --- |
| 把本地歌单同步到网易云，并告诉我哪些歌没找到 | 只读来源查询、有序歌曲引用、目标歌单写入、可重试回执 | 在同名不同录音、重复位置和部分匹配的夹具上，先准确展示计划及未匹配项。用户可选择提交 |
| 撤回上一次批量整理中的已成功部分 | 按项完成记录、原顺序、来源提供的反向操作 | 对仍可读写的目标验证补偿。目标已被用户修改或来源无法还原时，能给出具体可恢复范围 |
| 解释“这首歌为什么出现在我的周歌单” | 已有按周整理工作流、选曲理由和来源引用 | 可用合成数据从已确认的入选项回溯到依据，再评估是否需要持久化最小解释记录 |

当前子任务只用这些例子检验接口表达力。正式产品任务仍需各自确认来源能力、数据保留范围和用户验收场景。
