# 播放、队列、收藏与曲库动作验收

| 场景 | 原生入口及证据 |
| --- | --- |
| 暂停和下一首 | 助手工具复用 `AgentActions`，夹具用自然语言脚本调用并读取 Media3 状态。 |
| 队列读取及位置修改 | 原生队列分页返回试听用的安全名称和编号。夹具将重复媒体 ID 的第三项移到第二项，并核对旧 Bridge 读取结果和重复项的实际索引。 |
| 失效快照 | 原生队列变化后，使用旧批次移除曲目得到 `stale_reference`，现有队列保留。 |
| 曲目跨轮 | 本地查询结果在后一轮添加到既有队列，夹具核对 Media3 的曲目顺序。 |
| 红心 | 本地夹具只修改指定曲目所属来源的收藏状态。网易云红心经同账号的现有红心持有者提交并读回。 |
| 自建歌单及发现 | 合成网易云运输夹具核对歌单曲目、每日推荐和私人 FM 候选。账号变更后，旧歌单引用失效。 |
| 私人 FM | 原生播放沿用电台续播标记，编排动作返回 `private_fm_queue_locked`。 |

定向夹具为 `AmiExperienceFlowTest#assistantPlaybackCommandsAndFavoritesReachNativeState` 与 `ExperienceOnlineMusicNativeTest#assistantCollectionsAndDiscoveryPublishTheExactAccountScopedCandidates`。旧 Bridge 的 `player.*`、`queue.*` 等原生命令由执行器切到 Media3 控制线程，JSON 字段沿用原协议。

`compileDebugKotlin` 和 `assembleDebug` 已运行通过。定向仪器测试已在专用 API 36 模拟器通过。合成网易云响应覆盖账号隔离和读取，真实网易云账号下的红心写入与私人 FM 连续播放尚待验证。
