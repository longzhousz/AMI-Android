# Agent Bridge 接口

AMI 是 agent-music-interface。Agent 通过用户显式授权的 SAF 交换文件夹交换 JSON，不需要网络端口、常驻服务或 root。只有应用在前台时每 3 秒检查一次文件夹，单次最多处理 20 个请求，每个请求不超过 32 KiB。

应用内「AMI 助手」使用独立的模型工具目录。外部调用仍经交换目录的令牌、权限和确认流程处理。应用内入口见 [AMI 助手](USER_GUIDE.md#ami-助手与我的体验)。

## 启用与请求格式

在「设置 → AMI 助手 → Agent 与自动化」选择交换文件夹、生成令牌、启用外部调用，并按用途打开权限。令牌仅生成时显示一次，不写入结果或日志。

写入 `<request_id>.request.json`：

```json
{
  "request_id": "job-2026-001",
  "token": "<在设置中生成的令牌>",
  "action": "like.set",
  "payload": { "songId": "song-1", "liked": true }
}
```

`request_id` 只允许 1–80 个 ASCII 字母、数字、`_` 或 `-`。AMI 写出 `<request_id>.result.json`，随后删除请求文件：

```json
{
  "request_id": "job-2026-001",
  "action": "like.set",
  "status": "success",
  "ok": true,
  "created_at": "2026-11-17T00:00:00Z"
}
```

`status` 可以是 `success`、`duplicate`、`invalid_request`、`unauthorized`、`blocked`、`unknown_action`、`requires_ui`、`requires_confirmation`、`cancelled`、`timeout`、`conflict` 或 `failed`。只有 `success` 的 `ok` 为 `true`；失败时可能带固定枚举 `error`，不会带原始异常文本、URL、路径或令牌。

`payload` 禁止携带 `uri`、`path`、`token`、`cookie`、`apiKey`、`lyrics` 等字段，以及 `://` 或以 `/` 开头的字符串。命中时返回 `invalid_request` 和 `unsupported_field`。显式传入的 `payload` 须为 JSON 对象。`player.mode`、在线搜索与发现、曲目分页和统计报告的字段类型、枚举或日期格式错误时返回 `invalid_request` 和 `invalid_payload`。需要 SAF 授权或登录的操作只能在界面完成，对应 action 返回 `requires_ui`。

## 权限与动作

`agentPlayback` 默认开启。`agentQueue`、`agentReorder`、`agentTranslation`、`agentCache`、`agentOnline`、`agentLibrary`、`agentStats`、`agentPlaylists`、`agentCancel` 默认关闭。`like.read` 与 `like.set` 按 `payload.target` 追加检查来源权限。`lyrics.import`、`lyrics.clear` 同时需要 `agentLibrary`。

| action | 所需权限 |
| --- | --- |
| `player.pause` / `player.play` / `player.toggle` / `player.next` / `player.previous` / `player.seek` / `player.jump` / `player.mode` / `player.stop` / `player.get` | `agentPlayback` |
| `queue.get` | `agentPlayback` |
| `queue.set` / `queue.add` / `queue.remove` / `queue.clear` | `agentPlayback`, `agentQueue` |
| `queue.reorder` | `agentPlayback`, `agentQueue`, `agentReorder` |
| `album.open` | `agentLibrary` |
| `album.play` | `agentPlayback` |
| `album.reorderTracks` | `agentReorder` |
| `like.read` / `like.set` | `agentOnline` 或 `agentLibrary`，按 `target` |
| `online.likes.read` / `online.library.read` / `online.tracks.read` / `online.search` / `online.discover` / `online.library.refresh` / `online.likes.refresh` / `online.prepare.cancel` | `agentOnline` |
| `online.play` | `agentOnline`, `agentPlayback` |
| `playlist.manage` / `playlist.delete` | `agentLibrary` 或 `agentOnline`，按 `source`。写入还需 `agentPlaylists`，重排还需 `agentReorder`，播放还需 `agentPlayback` |
| `lyrics.translateCurrent` / `lyrics.clear` / `lyrics.models.read` / `lyrics.models.refresh` / `lyrics.model.set` / `lyrics.style.set` | `agentTranslation` |
| `lyrics.import` | `agentLibrary` |
| `library.scan` / `library.scan.cancel` / `library.remove` / `library.roots.read` / `library.roots.remove` | `agentLibrary` |
| `cache.getStats` / `cache.cleanupDryRun` / `cache.cleanupApply` / `online.cache.cleanupApply` | `agentCache` |
| `stats.report` / `stats.clear` | `agentStats` |
| `bridge.status` / `agent.requests` | 无额外权限 |
| `agent.cancel` | `agentCancel` |

### 播放与当前队列

`player.seek` 用 `positionMs`，`player.jump` 用 `index`，`player.mode` 用 `loop`、`one` 或 `shuffle`。`queue.get` 返回当前 Media3 队列的 `songIds` 和 `currentIndex`。`queue.set` 使用 `songIds` 与 `index` 重建队列；`queue.add` 使用 `songIds` 和可选 `index`；`queue.remove` 使用 `songIds`；`queue.clear` 清空队列；`queue.reorder` 用目标顺序的完整 `songIds`。队列操作只接受曲库中已有资料的歌曲；搜索或读取在线曲目得到的 `netease:` ID 须先由 `online.play` 加载，才能用于 `queue.set` 或 `queue.add`。队列操作在私人 FM 播放时返回 `failed`。`album.reorderTracks` 修改的是专辑持久曲序，不用于编排当前播放队列。

`player.seek` 的毫秒数从零到当前曲目时长，含起点和终点。`player.jump` 使用当前队列的零基下标，重复出现的歌曲按位置区分。两个字段接受能精确表示整数的数值及数字字符串。小数、溢出和越界返回 `failed`。`player.pause`、`player.seek` 和 `player.jump` 在提交前复核本次交换授权与播放权限。`success` 表示请求已提交，实际状态可用 `player.get` 或 `queue.get` 读取。

### 红心与在线

`like.read` / `like.set` 使用 `songId` 和显式 `liked`；`target` 省略时为本地红心，填 `cloud` 时为网易云红心。网易云红心返回 `ready` 为 false、存在未确认写入（`pending`）或未登录时拒绝执行。结果不会把封面或音源 URL 写回交换文件夹。

`online.search` 使用 `query` 和可选 `offset`；`online.discover` 使用 `kind`（`fm` 或 `daily`）。两者返回可播放状态与元数据，调用 `online.play` 时传回 `tracks` 和 `index`。`online.library.refresh`、`online.likes.refresh` 和 `online.prepare.cancel` 分别刷新在线曲库、刷新红心和取消正在准备的在线队列。

应用内助手与 Bridge 通过同一个 Harness 能力目录调用网易云查询和原生队列提交。Bridge 在交换目录核对令牌、请求编号和动作权限，播放准备后再次检查权限。助手按当前账号和展示批次解析序号。两种调用均以播放器状态确认实际起播。[能力契约](../.trellis/spec/backend/harness-kernel.md)

`online.library.read` 返回当前账号的收藏专辑与自建歌单 `collections`，以及「我喜欢的音乐」`liked`；每项含 `id`、`title`、`kind` 和 `count`，专辑另含 `artist`，不返回封面或音源 URL。`online.tracks.read` 使用 `id`、`kind`（`album`、`created`、`liked`，也可用 `playlist`）和可选 `offset`，按每页 30 首返回与搜索、发现相同的 `tracks`、`nextOffset` 和 `more`；取得后可直接传给 `online.play`。`online.likes.read` 仍返回红心歌曲 ID 与同步状态；需要歌曲资料时读取 `liked.id` 对应的歌单。

### 自建歌单

`playlist.manage` 的 `source` 为 `local` 或 `netease`。网易云需要当前账号登录。流程可用以下 `operation`。

| 操作 | 其余字段与返回值 |
| --- | --- |
| `list` | 可传 `offset`。每页最多 25 项，返回 `playlists`、`total`、`nextOffset`；每项有 `ref`、名称和歌曲数 |
| `read` | 传 `ref`。返回当前可查看的曲序、`trackBatch` 与 `complete` |
| `search` | 传 `query`。返回同来源歌曲候选与 `batchId` |
| `create` / `rename` | 传 `name`。改名再传 `ref`，成功后返回目标歌单 |
| `add` | 传 `ref`、搜索的 `batchId` 和从 1 开始的 `number` |
| `remove` / `play` | 传 `ref`、读取的 `trackBatch` 和从 1 开始的 `number`；实际起播以播放器为准 |
| `reorder` | 传 `ref`、读取的 `trackBatch` 及包含全部原序号的 `order`。需 `complete=true` |

网易云歌单暂以首 50 项提供曲目资料。曲数大于已读回数量时仍可按已显示的序号选曲，整单重排需要完整曲序。

`playlist.delete` 的 payload 只带 `source` 和 `ref`。待确认界面显示目标歌单。确认时核对授权轮次、账号、来源、完整引用和歌单摘要（含原生 ID、名称与曲目数），变更后须重新发起请求。歌单引用最长 15 分钟，账号切换、令牌重置、权限撤销或更换交换文件夹后重新读取。调用返回结果未知时，先读取歌单核对，避免用新编号重发建单。

### 歌词、曲库、缓存与统计

`lyrics.translateCurrent` 可传 `force`；`lyrics.clear` 与 `lyrics.import` 使用现有歌曲、歌词文件夹能力；`lyrics.model.set` 使用 `selection` 与可选 `automaticUpdates`；`lyrics.style.set` 使用不超过 2000 字的 `style`。译文正文和私有一个人路径不会进入结果文件。

`library.scan` 可传 `afterCurrent`；`library.scan.cancel` 取消正在进行的扫描；`library.remove` 用 `songId`；`library.roots.read` 返回文件夹的 SHA-256 标识而不返回原始 URI；`library.roots.remove` 用 `scope`（`music` 或 `lyric`）和该标识。`cache.getStats` 与 `cache.cleanupDryRun` 返回有界统计。`stats.report` 使用 `scale` 与 `anchor`，只返回聚合结果，最多十项排行。

`stats.report` 也可以在同一项 `agentStats` 权限下查询相对日期。请求必须恰好提供下列三项，不能混用 `scale` 和 `anchor`。

| 字段 | 取值 |
|---|---|
| window | TODAY、YESTERDAY、WEEK、LAST_WEEK、MONTH、LAST_MONTH、YEAR、LAST_YEAR、DAYS_7、DAYS_30 |
| topic | SUMMARY、SONGS、ARTISTS、ALBUMS、DISCOVERIES、HABITS、COMPARISON、COUNTS |
| limit | 1 至 5 的整数 |

例如 `{"window":"WEEK","topic":"SONGS","limit":3}` 查询本周实际聆听时长前三名。响应中的 start、last、previousStart、previousLast 都是本地日期，含首尾日。正在进行的日历周期对比上一周期相同天数，最晚到上一周期的末日。previousMillis 在历史覆盖不足或 incomplete 为真时省略。ranking 仅包含名称、署名和累计毫秒数。SUMMARY 最多列一首，HABITS 提供高峰日、时段和最长连续天数。COUNTS 不返回播放次数，现有计数器只支持时长和去重曲目数。

## 确认、取消与边界

`cache.cleanupApply`、`online.cache.cleanupApply`、`stats.clear`、`playlist.delete` 先返回 `requires_confirmation`，并在交换文件夹写出 `<request_id>.pending.json`。在 Agent 设置中确认或拒绝后，按当前权限处理并写最终结果，随后删除原请求。确认请求 15 分钟后超时；进程重启后遗留的 pending 文件也会在轮询中按超时或原请求缺失收尾。授权和确认由用户在原生界面完成。

确认和原生播放提交都会复核扫描时的授权轮次。准备期间撤销目录授权、重置令牌或关闭 Bridge 时，`online.play`、`player.pause`、`player.seek`、`player.jump` 和待确认动作均会被拦截。目录仍可写时，结果文件的状态为 `blocked`。

拥有「取消其他自动化请求」权限的令牌持有者可以用 `agent.cancel` 和 `target_request_id` 取消尚未完成的执行，或取消尚待确认的歌单删除。被取消请求的结果为 `cancelled`。找不到目标时返回 `conflict`。`agent.requests` 返回待确认和执行中请求的 ID、动作、状态、时间与字节数。`online.prepare.cancel`、`library.scan.cancel` 分别取消对应的应用流程。

登录、退出、Webview Cookie、令牌生成／重置、交换文件夹和曲库文件夹授权、手动关联歌词、备份导出／恢复、更新安装只允许在界面操作；其 action 若被 JSON 调用，返回 `requires_ui`。Bridge 不接受 JSON 调用方传入的 URI 或路径，只使用此前在界面授权的 SAF 目录；打开 `agentLibrary` 后，`library.scan` 会扫描已授权音乐与歌词根目录，`lyrics.import` 会扫描已授权歌词根目录。Bridge 不保存请求 payload 或令牌，不新增网络监听端口。
