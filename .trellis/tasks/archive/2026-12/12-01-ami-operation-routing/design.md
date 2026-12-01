# 从动作注册到用户看到的结果

代码依据为 `14f1a81`。下文出现的次数是源码可数的调用结构，耗时和分配需在当前实现另行测量。

## 一份目录对应一轮发送

[ExperienceChatHolder.kt](../../../../../app/src/main/java/com/longzhousz/ami/ExperienceChatHolder.kt) 的 `send` 同步取得 `host.context()` 和 `host.tools`。工具定义已经按轮生成。[ExperienceRuntime.kt](../../../../../app/src/main/java/com/longzhousz/ami/ExperienceRuntime.kt) 的 `origin` 和 `tools` 分别调用 `harness.catalog(session)`。[ExperienceMusicHarness.kt](../../../../../app/src/main/java/com/longzhousz/ami/ExperienceMusicHarness.kt) 的 `executeNative` 为找到工具重新建目录，然后 [HarnessKernel.kt](../../../../../app/src/main/java/com/longzhousz/ami/core/harness/HarnessKernel.kt) 的 `executeModel` 再扫描该来源的注册项。能力可用性可能涉及目录授权，重复展开会重复执行这些判断。

建议在现有 host 同步入口一次捕获账号轮次、页面访问、播放修订、已展示批次和可见工具。上下文、工具列表与「导出名 → 注册项」映射从这次结果生成。按原有声明顺序生成模型用的列表，对模型不可见的键继续隐藏。容器只存静态描述、已展示的编号和对象引用所需的最少元信息。确认或下一轮不复用上一次采样的授权结论。取得页面/账号后若在捕获期间已切换，按既有过期规则终止，下一次发送重新生成。

在已有 kernel 构造器把每个 provider 的操作一次建立两个索引。一个按 `HarnessKey` 实例身份查找，以维持类型绑定。另一个按来源内模型工具名查找。继续验证 provider、键名、别名的重复注册，保持来源间同名能力合法。[ExperienceTools.kt](../../../../../app/src/main/java/com/longzhousz/ami/ExperienceTools.kt) 现有导出名称含 provider 长度、ID 和模型工具名，且有长度/字符限制。保留这些规则。助手分组工具如搜索和歌单管理继续从同一次目录聚合来源。模型请求只可解析本轮已展示的名称，Bridge 仍使用其现有调用方权限和动作协议。

执行前重新核对 caller、账号、访问轮次、引用所属来源及实时可用性。写动作沿用 `HarnessWrites` 的 prepare、确认、commit 及 reconcile 顺序，实际提交点再核验。搜索批次中某项后来失去读取权限时，使旧引用失效，保留其他编号的原义。授权撤回、会话切换或上层取消后禁止延迟回调发布新成功结果。可选的历史消息大小缓存只考虑已冻结的消息组，并须先拿到序列化火焰图或计数证据。不放进首批交付条件。

## 三个动作共用一条执行路径

[AgentPlaybackHarness.kt](../../../../../app/src/main/java/com/longzhousz/ami/data/AgentPlaybackHarness.kt) 的 `controlPlayback`、`controlQueue` 已解析模型输入，又构造 JSON 调 `AgentActions.execute`。[AgentActions.kt](../../../../../app/src/main/java/com/longzhousz/ami/data/AgentActions.kt) 的 `dispatch`、`seek` 和 `jump` 再次按字符串分派和取值。先在现有动作持有者提供三个内部方法即可。保留播放器原先的主线程边界与 `actForAgent` 的使用条件。模型侧仍走 Harness 的来源、权限和参数验证。[AgentBridge.kt](../../../../../app/src/main/java/com/longzhousz/ami/data/AgentBridge.kt) 保留请求认证、开关、调用去重、取消、结果编码。

| 动作 | 入口差别 | 共享动作及可观察结果 |
| --- | --- | --- |
| 暂停 | 助手核对当前上下文、连接和曲目。Bridge 接受既有 `player.pause` 载荷 | 调用一次播放器 pause，维持调用方原来的 status。播放状态通过播放器观察 |
| 定位 | 两端的 `positionMs` 取毫秒。保持各自的错误映射 | 主线程按当前时长核验范围，调用一次 seek。覆盖起点、终点、负数及超时长 |
| 跳转 | 助手验证 `queueBatchId`、可见的 1 基编号、完整队列及歌曲可读，转换一次。Bridge 的 `index` 是当前队列 0 基下标 | 带真实队列下标调用 jump。保留各自私人 FM 检查行为，副作用前复核下标。重复 media ID 的两行分别验证 |

`Submitted` 表示动作已提交，播放器实际状态另行观察。`Complete`、待确认、取消、过期、提交结果不明与不可用分别保留。QQ 官方页验证「选中哪一首、打开哪个官方页、打开失败如何提示」。AMI 播放器的状态来自 Media3。Bridge 对无登记动作已有入口过滤，但 `AgentActions.dispatch` 的最终分支当前能生成默认 success。盘点所有合法空操作及 requires-ui 后将无执行路由改为协议已定义的未知动作结果，增加「已登记但遗漏实现」回归夹具。详见 [Bridge 协议](../../../../../docs/AGENT_BRIDGE.md)。

## 来源身份与组合能力

[WeeklyPlaylistWorkflow.kt](../../../../../app/src/main/java/com/longzhousz/ami/core/harness/WeeklyPlaylistWorkflow.kt) 的 `match` 直接识别本地历史摘要与网易云远程 ID。保留历史键可读。先用契约测试固化精确匹配，再按需要把这两种键的生成移到现有来源边界。跨源同名同歌手仅保留为候选，由用户消歧。第三来源缺乏稳定录音身份时只能返回候选。同一来源内的对象还要验证账号、类型与当前访问。跨账号或跨源写歌单不得借用匹配到的曲目 ID。周歌单的批量检索、QQ 原生播放和新增商业授权分别依赖独立证据与任务。本子任务用测试源检查扩展成本及行为。

## 两层写入回执的寿命

| 所有者 | 去重身份与寿命 | 必须保留的行为 |
| --- | --- | --- |
| [HarnessWrites.kt](../../../../../app/src/main/java/com/longzhousz/ami/core/harness/HarnessWrites.kt) | 单个内核实例，默认最多 128 个请求。索引包含 caller、sessionId、requestId，绑定包含 account、操作键、目标与参数摘要 | 同请求可查询既有结果。参数冲突、换账号、执行中、待确认分别按现有状态处理。满额对新请求返回 request_limit。新实例具有新的运行期表 |
| [NeteasePlaylistCreateJournal.kt](../../../../../app/src/main/java/com/longzhousz/ami/data/NeteasePlaylistCreateJournal.kt) 与 [NeteasePlaylistGateway.kt](../../../../../app/src/main/java/com/longzhousz/ami/data/NeteasePlaylistGateway.kt) | 持久 AtomicFile，全日志最多 1024 笔。key 包含 caller、caller 对应命名空间及请求 ID 摘要。票据绑定远端账号、歌单名摘要、随机暂存名及恢复进度 | 首次发建单请求前先记录。丢回包按账号与暂存名或已知 ID 对账。重启、满额、重复点击均不能重新发创建。已有票据达到容量时仍可更新。当前全量 JSON 读、写、回读分别计时 |

本次维持格式、上限与过限反馈。LRU 淘汰会把已执行的旧 ID 再次当作新请求，直接重发可能创建第二份歌单。若测量证明长时间使用会耗尽或读取成本不可接受，提交单独决策，给出实际占用分布、按状态拆分后的保留期限、旧请求过期判定、重启与降级兼容及用户可理解的恢复方式，经确认再改变策略。
