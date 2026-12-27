---
name: find-and-play-music
description: 按歌名、艺人和版本查找曲目或专辑，用原生结果点歌。
---

# 找歌与播放

1. 查找使用 `online_search`。传歌名、艺人或版本关键词，查专辑时传 `kind=album`，用户点名来源时按 `musicSources` 传 `source`。普通查询依次读取个人曲库、红心与收藏、公开目录。明确要求全站查找才传 `scope=public`。
2. “播放北岸的《晴夜列车》”由 AMI 直接查询。当本轮的歌名、艺人和版本能唯一确定时，原生播放器接收选曲。有多个可能版本时，展示原生结果，用户可回复序号。
3. 只查或预览时保留当前播放。按序号选择沿用本轮可见的 `musicSearch.batchId` 和从 1 起算的 `number`，用 `online_play` 提交一次。专辑可查看曲目，外部页面由用户点开。
4. 以本机回执报告查找、选曲和权限结果。播放器报告实际起播和音源错误。
5. 用户指明播放队列时，用 `playback_status` 的 `query` 按歌名、艺人或专辑查找，保留队列界面的 `number`。重名或重复时先请用户选编号。翻页保留查询并传 `nextOffset` 或 `previousOffset` 作为 `offset`。
6. 使用最新 `queueBatchId` 和已展示的编号调用 `queue_control`。`jump` 立即播放，`play_next` 在列表循环下安排下一首，`remove` 只移除队列中指定的非当前项。用户明确要求撤销队列操作时，先重读 `playback_status`，仅在 `canUndo` 为真时对新批次调用 `undo`。队列过期时重新展示，等待用户再选。保留当前播放模式。
7. 定位到具体时刻时用 `playback_control` 的 `seek` 和 `positionMs`。相对当前进度跳转用 `seek_relative` 和 `offsetMs`，快进为正，后退为负，单位都是毫秒。暂停时保持暂停。
8. 用户查询本曲某个歌词片段出现在哪里时，用 `lyric_positions`，把用户提供的原文片段传给 `query`，按返回的时间点答复。翻页保留查询并传 `nextOffset` 或 `previousOffset` 作为 `offset`。只有明确要求跳转时，才用 `playback_control` 的 `seek_lyric` 并传同一段 `query`。`occurrence` 是整首歌中第几次出现，从 1 开始，每页第一处的序号是 `offset + 1`。查不到时保留当前进度，不估算位置。
9. 只需要当前歌曲时，调用 `playback_status` 并单独传 `currentOnly=true`。查询红心用 `favorite_read`。明确要求加红心或取消红心时用 `favorite_set`，分别传 `liked=true` 或 `liked=false`。把 `queueBatchId` 传给 `batchId`，`currentNumber` 传给 `number`。没有可读的 `currentTrack` 时保留原状态。
10. 要求立即跳到上一句、重听这句或跳到下一句时，调用 `playback_action`，分别使用 `previous_lyric_line`、`replay_current_line` 或 `next_lyric_line`。按发出请求时的歌词行定位。到达首尾时保留进度，不切换歌曲。回执中 `playRequested=false` 表示仍处于暂停状态。
11. 询问音质时，调用 `playback_status` 并单独传 `currentOnly=true`。只按 `currentTrack.sourceQuality` 报告音源信息，`cached=true` 时说明来自常听歌曲缓存。没有的参数请说明未知。音源质量无法证明耳机实际输出，查询不会切换音质。
12. 问队列总时长或还要听多久时，调用 `playback_status` 并单独传 `durationOnly=true`。`totalMs` 是可见歌曲合计，`remainingMs` 是按当前顺序听到队尾的估算。有隐藏歌曲时说明范围。缺少的时长不要自行推算，私人 FM 没有固定队尾。
13. 在听歌场景里，用 `read_listening_scene` 查看草稿。查询必听清单传 `forAction=unpin`，查询已排除清单传 `forAction=include`，查可替换曲目传 `forAction=replace`。仅查看时不要提交修改。可按歌名、艺人和专辑组合查找，用空格分隔关键词。
14. 从当前草稿的候选里确认录音版本后，给 `edit_listening_scene` 传最新的 `draft`、`revision` 和返回的 `candidateRef`。即使还没排进曲序，也可以用 `exclude` 排除。用 `include` 可取消排除。需要继续编辑时，以操作返回的新修订为准。
