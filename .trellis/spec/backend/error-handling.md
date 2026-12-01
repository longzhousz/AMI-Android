# Error Handling

> 约束 `core/`、`data/`、`playback/`、根包状态持有者、`ui/` 提示层与 Agent 桥的错误处理。背景见 [状态、检查与诊断](../../../docs/ENGINEERING.md)、[本地与在线数据边界](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md)、[播放流程](../../../docs/PLAYBACK_FLOW.md)、[备份恢复](../../../docs/DATA_BACKUP.md)、[Agent Bridge](../../../docs/AGENT_BRIDGE.md)。原则：错误在边界收口；诊断只留固定枚举和异常类型；UI 显示固定短句或截断后的简短原因，绝不把异常对象、原始消息、URL、路径、Cookie 或密钥带入日志、备份或 Agent 结果。

## Recording Model

`core/ErrorJournal.kt` 是唯一的错误码枚举；新增记录点优先复用已有语义码，只有语义确实不存在时才扩展枚举：

```kotlin
enum class ErrorCode {
    PLAYER_COMMAND,
    ONLINE_QUEUE,
    ONLINE_DISCOVERY,
    ONLINE_LIBRARY,
    ONLINE_FAVORITES,
    LYRICS_READ,
    LYRICS_IMPORT,
    LYRICS_PREFETCH,
    TRANSLATION,
    TRANSLATION_KEY,
    TRANSLATION_CONNECTION,
    LIBRARY_WRITE,
    LIBRARY_SCAN,
    CACHE_MAINTENANCE,
    BACKUP_EXPORT,
    BACKUP_RESTORE,
    UPDATE_INSTALL,
    LISTENING_WRITE,
    STRICT_MODE,
}
```

`ErrorEntry` 只有 `code`、`type`、`time`（`core/ErrorJournal.kt:27-31`）。`ErrorJournal` 默认容量 50、只接受 1–100，`record()` 用 `@Synchronized` 环形淘汰，`type` 只保留匹配 `[A-Za-z0-9_.$]{1,80}` 的异常类名，否则记为 `UnknownException`（`core/ErrorJournal.kt:34-67`）。不增加 `Throwable`、message、stack、URI 或账号字段；`ErrorJournalTest.kt:7-22` 已断言 60 条后只留 50 条，且 Cookie、路径、token 文本不会出现在 `recent()`。

`data/AppDiagnostics.errors` 是进程内单例（`data/AppDiagnostics.kt:8-9`），不落盘、不上传、不跨进程；Debug 的 StrictMode 违规也写同一记录（`AmiApplication.kt:21-24`）。`recent(limit = 5)` 每行只输出 UTC 时间、错误码和异常类型（`core/ErrorJournal.kt:60-63`）。

注意：`LIBRARY_SCAN`、`CACHE_MAINTENANCE` 目前只在枚举中定义、没有记录点；扫描失败走 `ImportState` 错误列表（见 SAF 节），不要误以为会出现在 `AppDiagnostics`。翻译模型列表刷新失败也只写 `TranslationModelCatalog.state.error`，不记录 `ErrorJournal`（`TranslationModelCatalog.kt:108-133`）。

## Boundary Map

只在用户可感知操作失败的最外层边界记录一次，深层解析函数不重复记录；记录后给固定文案，不把异常继续抛给 UI：

| 边界 | 错误码 | 代码位置 |
| --- | --- | --- |
| 播放命令 | `PLAYER_COMMAND` | `PlaybackStateHolder.act()`，PlaybackStateHolder.kt:126-140 |
| 歌词读取 / 邻曲预取 | `LYRICS_READ`、`LYRICS_PREFETCH` | PlaybackStateHolder.kt:355-402 |
| 网易云译文读取 | `LYRICS_READ` | `PlaybackStateHolder.showNeteaseTranslation()`，PlaybackStateHolder.kt:234-242 |
| 歌词导入 | `LYRICS_IMPORT` | LibraryStateHolder.kt:138-153 |
| 翻译 / 密钥 / 连接测试 | `TRANSLATION`、`TRANSLATION_KEY`、`TRANSLATION_CONNECTION` | PlaybackStateHolder.kt:193-296 |
| 本地保存（收藏、曲序、移除、清歌词、清缓存） | `LIBRARY_WRITE` | `persistAction()`，LibraryStateHolder.kt:115-134 |
| 在线曲库 / 队列 / 推荐 / 红心 | `ONLINE_LIBRARY`、`ONLINE_QUEUE`、`ONLINE_DISCOVERY`、`ONLINE_FAVORITES` | OnlineStateHolder.kt:91-323 |
| 统计写入 | `LISTENING_WRITE` | ListeningStatsStore.kt:114-135 |
| 更新安装 | `UPDATE_INSTALL` | MainActivity.kt:30-40 |
| 备份导出 / 恢复 | `BACKUP_EXPORT`、`BACKUP_RESTORE` | `backupOperation()`，LibraryStateHolder.kt:98-112 |

Media3 的播放/解码/网络失败不走 `ErrorJournal`：`PlaybackService` 用 `neteasePlaybackError()` 生成固定提示写入 `cloud.playbackFailure`，并用 `android.util.Log` 只记录数字错误码和最多 12 层 cause 的类名（PlaybackService.kt:313-322）。

## Cancellation and Isolation

- 在会把失败转成 UI 文案或 Agent 结果的宽泛 `catch` 中，先 `catch (cancelled: CancellationException) { throw cancelled }`；`runCatching` 的 `onFailure` 里也要 `if (it is CancellationException) throw it`（PlaybackStateHolder.kt:270-283）。
- 取消不记诊断，`finally` 只清理资源。Bridge 超时返回 `STATUS_TIMEOUT`。当调用协程仍存活且请求已被 `agent.cancel` 结算，`executeSafely` 返回已有的 `STATUS_CANCELLED`，即使 `select` 先观察到执行子协程的取消。调用协程自身取消继续向上传播。
- 账号切换在 `NeteaseLikes.set` 和 `NeteaseAccount.stream` 中以 `CancellationException("网易云账号已变化")` 表示；必须继续抛出，不记录、不提示（NeteaseLikes.kt:51, 62；NeteaseAccount.kt:462, 471, 515, 527）。
- 歌词按 `LyricsKey(id, revision, model, style)` 加 `translationEpoch` 校验后才发布，旧请求不能覆盖新歌或新译文（PlaybackStateHolder.kt:94-109, 176-185）。
- 在线分页回写前检查列表 key、访问轮次 `selectedVisit` 和 `likes.session`，旧访问或旧账号的响应直接丢弃（OnlineLibraryScreen.kt:253-293）。
- 红心 `reset()` 递增 `session`；旧 session 的请求和回滚不得写新账号（NeteaseLikes.kt:22, 41-88）。
- 扫描取消时 `finally` 仍 flush 已完成批次，但取消继续向上抛（LibraryScanner.kt:294-305）。

## Network and Parsing

- 直连第一方网易云接口的请求只通过 `NeteaseTransport`；`CloudMusic` 的连接端（电脑端）模式走自己的 `CloudConnection`/`HttpURLConnection`，不要把两者合并（CloudMusic.kt:635-660）。
- `NeteaseTransport` 只访问 `music.163.com` / `interface.music.163.com` / `interfacepc.music.163.com`。路径必须匹配 `[a-z0-9/]+` 且不含 `//`，Cookie 不超过 16 KiB 且不得含 CR/LF，常规请求连接/读取超时 7 s/12 s（首页预热 5 s/5 s），禁用重定向，响应读取在 15 s 内且不超过 2,000,000 字符；HTTP 401 与业务码 301/302/401 转 `NeteaseLoginExpired`，其他非 200 转 `NeteaseRequestRejected(code)`，JSON 解析失败给固定文案（NeteaseTransport.kt:31, 49, 144, 193-195, 216-243）。
- 真正的网页登录失效立即停止：不得回退匿名会话、试听、替换音源或其他账号。只有客户端端点拒绝、未返回完整音源或网络失败时，才按客户端 → 第一方桌面端点 → 网页端点的固定顺序重试，本次解析不重复已失败的客户端上下文，最多六次 v1 请求加一次原有 HQ 回退。VIP 不等于所有歌曲有权限，音质以响应实际返回档位为准，仍校验歌曲 ID、第一方 HTTPS、完整时长与试听标记（[播放流程](../../../docs/PLAYBACK_FLOW.md)、[产品约束](../../../docs/PRODUCT_CONSTRAINTS.md)）。
- `NeteaseAccount.request` 用 `require`/`error` 抛固定中文消息（如“这张歌单过大，暂时无法载入”，NeteaseAccount.kt:255），不透传服务端原始消息（NeteaseAccount.kt:175, 236-307）。
- 连接端模式是例外：`CloudMusic.read` 会把自己电脑端返回的 `error` 字段截断 150 字符后抛出（CloudMusic.kt:694），该文本可进入 UI；不要把它扩展成日志、备份或 Agent 结果，也不要把原始 payload 写进 `AppDiagnostics`。
- 播放错误经 `neteasePlaybackError()` 按异常类型和数字错误码映射，只读取第一方异常的固定文案，不读取底层任意异常消息（PlaybackErrors.kt:10-37；PlaybackErrorsTest.kt:10-30）。
- 音源诊断只保留公开歌曲 ID、csrf 是否存在、固定路由/档位别名、URL 是否 `present`、trial 标记和数字状态；失败诊断最多三条并按 session 过滤（NeteaseAccount.kt:514-523；NeteaseAudio.kt:62-72）。音源 URL 只驻内存、最多三条、换账号或过期失效，不落盘（NeteaseAccount.kt:443-536）。
- 新增网络代码不得记录 Cookie、请求头、响应正文、签名 URL 或原始异常消息；需要证据时只报固定字段和数字码。

## SAF, Files, and Database

- SAF 遍历按根目录、按单文件分别捕获：根目录 `SecurityException` 提示重新授权；单文件失败把 `e.message?.take(100)` 写进内存 `ImportState.errors` 后继续，其他文件仍导入（LibraryScanner.kt:66-76, 294-306）。根目录失败还会带 URI 的 `lastPathSegment`。这些条目不写 `AppDiagnostics`、备份或 Agent 结果，也不含账号或网络内容。
- 所有流用 `use` 关闭；读取有字节上限：封面 16 MiB、歌词 2 MiB、备份 64 MiB、Agent 请求 32 KiB（LibraryScanner.kt:357, 364；PersonalDataBackup.kt:35, 296-338；AgentBridge.kt:178-180, 284-299），不整库复制。
- `ImportWorker` 取消时保留已完成批次并继续抛出；普通异常只置 `ImportState` 失败文案并返回 `Result.failure()`（ImportWorker.kt:44-58）。
- 备份解析失败必须关闭并删除临时库后原样重抛（PersonalDataBackup.kt:103-151）；合并在现有事务内执行，取消/异常回滚，不留下半份数据。
- 只允许资源清理型 `catch (Throwable)` 且必须重抛（现有两处：PersonalDataBackup.kt:145-150、OnlineArtworkCache.kt:180-183）；不要把取消或整批解析错误吞成空数据。可选资源（封面、会话预热、在线音频缓存预热、单个坏 Agent 请求）可以跳过，但不能影响主流程或掩盖真正的失败。
- 重扫/导入失败不得删改已有用户数据：`upsert` 的 UPDATE 不含 `favorite`、`user_order`、`imported_at`，单文件失败只跳过该文件（见 [第 8 节不变量](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md#8-重构必须保持的不变量)）。

### 本地播放授权复核

本地歌单和本地 Agent 播放在提交时各调用一次 `LocalMediaAccess.submissionGrantCheck()`，用返回的检查函数过滤准备好的队列。一次提交内，同一个送检 URI 的允许和拒绝结果均复用。树内文档使用树 URI，单独授权的文档使用完整文档 URI。同一 authority 下的文档可能有不同权限，源 URI 与播放 URI 各自需要通过。文件可读性在后台准备时检查，未知 scheme 在提交时拒绝。

准备和提交各自复核当时的权限。选中项失效时提交回调次数为零，其他失效项从本次队列去除并按保留顺序重新定位。Agent 还比对曲目 ID 和两种 URI。该来源本身在 `MusicCommit` 中复核曲目授权，因此注册时用 `recheckMusicAvailabilityOnCommit = false` 省去内核的宽泛来源探测。入口仍校验调用授权、上下文和单次提交身份。

`LocalPlaybackPermissionTest` 验证撤权、重新授权及每个有效 URI 的查询次数。权限结果的使用范围限于本次提交，后续文件打开失败继续交由播放器处理。

## UI Presentation

- 主应用提示走 `AmiViewModel` 的 `MutableStateFlow<String?>`：`showMessage()` 覆盖，`consumeMessage(value)` 用 `compareAndSet` 只清同一条，旧 Snackbar 结束不会吞掉新错误（AmiViewModel.kt:25-26, 47-53；AmiApp.kt:160-163）。手机随播的 `PhoneMusicViewModel` 另有自己的 `message` StateFlow。
- Snackbar 文案通常是固定中文短句或固定模板（可含数字和资源字符串），失败时给下一步建议（重试、检查权限、检查网络），不拼接堆栈或完整响应。`TranslationModelCatalog` 的刷新错误会带截断 100 字符的第一方 `IllegalStateException`/`IllegalArgumentException` 消息（TranslationModelCatalog.kt:124-130）。
- 在线曲库/收藏分页、CloudMusic 连接、登录和手机翻译页面显示 `failure.message?.take(120/150)` 并带固定兜底（OnlineLibraryScreen.kt:291；CloudMusicScreen.kt:99, 302, 358；NeteaseLoginActivity.kt:76；PhoneMusicViewModel.kt:170）。这是现存例外：不得去掉截断和兜底，也不得把这种展示扩散到新的异常对象、堆栈、请求/响应或 URL。
- 播放错误可带“复制诊断”动作，但只在本曲存在音源诊断时出现，且必须用户点击才复制（AmiApp.kt:167-177；PlayerScreen.kt:101-122）。
- `copyPlaybackDiagnostics` 只在用户主动复制时拼接版本、API、机型和最近五条错误（PlayerScreen.kt:296-311），不自动发送、不写文件。
- 不新增诊断面板、后台上传、日志轮转或错误历史界面；StrictMode 只在 Debug 启用（AmiApplication.kt:21-24；AppDiagnostics.kt:11-30）。

## Agent Protocol

- 确认类动作先写 `.pending.json`，由用户在 Agent 设置中决定；JSON 调用方不能替用户确认（AgentBridge.kt:370-405；[Agent Bridge](../../../docs/AGENT_BRIDGE.md)）。
- 确认后的执行仍走同一持有者路径：`confirmBridgePending` -> `AgentActions.execute` -> 现有 holder 方法，不新增旁路（LibraryStateHolder.kt:170-173）。
- 权限判断只在 `AgentBridge.hasPermissions()`：先取 `AgentProtocol.permissionsFor(action)`，再按 `like.*` 的 `target` 追加 `agentOnline`/`agentLibrary`，`lyrics.import`/`lyrics.clear` 一律追加 `agentLibrary`（AgentBridge.kt:301-313）；不要只改协议权限表。
- 新增 action 必须归类：需要界面授权、凭据、文件选择或安装的进 `AgentProtocol.uiOnlyActions` 并返回 `requires_ui`；破坏性操作进 `confirmationActions`；其余在 `permissions` 声明权限，不留下空权限集。payload 统一经 `forbiddenPayloadField` 拒绝 `uri`、`path`、`cookie`、`token`、`apiKey`、`lyrics` 等字段及含 `://` 或以 `/` 开头的字符串；确认请求 15 分钟未处理按超时收尾，进程重启遗留 pending 也要清理；Bridge 只走 SAF，不新增网络监听端口（AgentProtocol.kt:99-133、AgentBridge.kt:243-251,428-432）。
- 结果只写固定 `status`/`error` 枚举。普通异常转 `STATUS_FAILED`，45 秒超时转 `STATUS_TIMEOUT`，显式请求取消回传已结算的 `STATUS_CANCELLED`（`AgentBridge.executeSafely`）。
- payload、令牌、URI、路径不写结果、不写库；`finalize` 只写 request_id/action/status/ok/created_at、可选 `error`/`data`，并记一条动作状态（AgentBridge.kt:471-498）。Bridge 轮询自身异常不能影响播放（AgentBridge.kt:182-188）。

## Forbidden Patterns

- 在会把失败转成 UI 文案或 Agent 结果的覆盖 `catch` 中吞掉 `CancellationException`，或宽泛 catch 不先重抛取消。
- 把异常对象、`message`、堆栈、请求/响应、URL、文件路径、Cookie 或密钥写进日志、备份或 Agent 结果。
- 为“可能失败”加无限重试、周期轮询或后台补偿队列；只允许用户动作或下一次真实检查点触发重试（统计写入的 256 桶上限见 ListeningStatsStore.kt:63-135）。缓存音源损坏的每首歌一次 `cacheRetry` 是既有例外，必须保持一次性（PlaybackService.kt:313-339）。
- 用卸载、清数据或重建数据库解决兼容问题；迁移在现有库上执行（`LibraryDatabase.onUpgrade`），失败不应通过删除用户数据兜底。
- 为了记录新增错误面板、诊断上报、文件日志或扩大枚举；`ErrorJournal` 不是事件日志。
- 在 suspend 中 `runCatching` 后忘记重抛取消，或把 `TimeoutCancellationException` 误当取消。
- 在新增边界直接显示任意 `Exception.message`、堆栈或原始响应；现有截断兜底只允许保留在 UI Presentation 列出的位置。
- 把 `Throwable` 当通用 catch；除“清理后重抛”外只捕获 `Exception`（现有两处：PersonalDataBackup.kt:145、OnlineArtworkCache.kt:180）。
- 刷新 detekt 基线来掩盖新增的宽泛捕获；确属 SAF/解析/数据库边界时用局部 `@Suppress("TooGenericExceptionCaught")` 并写明理由（示例：LibraryStateHolder.kt:98、PersonalDataBackup.kt:103、PlaybackStateHolder.kt:215），再运行 `./gradlew spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug`。

## Examples

边界记录 + 取消重抛，来自 OnlineStateHolder.kt:91-103：

```kotlin
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    AppDiagnostics.errors.record(ErrorCode.ONLINE_LIBRARY, failure)
    _onlineLibrary.update { current ->
        current.copy(
            refreshing = current.albumsLoading,
            playlistsLoading = false,
            playlistsError = "歌单暂时无法刷新",
            error = "曲库暂时无法刷新",
        )
    }
}
```

网络状态映射为固定异常，来自 NeteaseTransport.kt:216-243：

```kotlin
val status = http.responseCode
if (status == 401) throw NeteaseLoginExpired()
if (status != 200) throw NeteaseRequestRejected(status)
// ...
when (result.optInt("code")) {
    200 -> return result
    301, 302, 401 -> throw NeteaseLoginExpired()
    else -> throw NeteaseRequestRejected(result.optInt("code"))
}
```

乐观更新失败按 `before` 回滚，并且只回写同一账号 session，来自 NeteaseLikes.kt:69-87：

```kotlin
} finally {
    synchronized(lock) {
        val current = state.value
        if (current.session == session) {
            state.value =
                current.copy(
                    ids =
                        if (success) {
                            current.ids
                        } else if (before) {
                            current.ids.add(id)
                        } else {
                            current.ids.remove(id)
                        },
                    pending = current.pending.remove(id),
                )
        }
    }
}
```
