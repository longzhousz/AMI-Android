# Logging Guidelines

> 适用于 `app/src/main/java/com/longzhousz/ami/` 下的 Kotlin 代码。摘要自[状态、检查与诊断](../../../docs/ENGINEERING.md)、[播放流程](../../../docs/PLAYBACK_FLOW.md)、[本地开发](../../../docs/LOCAL_DEVELOPMENT.md)与[数据边界](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md)；具体隐私边界以原文档为准。
>
> 行内 `Class.kt:line` 相对 `app/src/main/java/com/longzhousz/ami/`；`docs/` 与测试路径相对仓库根目录。

## Diagnostic Channels

- 业务边界的已处理异常写 `AppDiagnostics.errors`（进程内唯一的 `ErrorJournal`），不写 `android.util.Log`；journal 只保留固定枚举、异常类型和 UTC 时间，可安全交给用户复制。
- 例外一：Media3 播放、解码与网络失败不走 journal。`PlaybackService` 把错误映射为固定用户提示并写入 `cloud.playbackFailure`，只用 `Log.w` 记录数字错误码和 cause 类名（`playback/PlaybackService.kt:310-323`、`docs/PLAYBACK_FLOW.md:27`）。
- 例外二：`AppUpdateWorker` 的失败只写固定码 `check_unavailable`（`data/AppUpdates.kt:313-323`）；本地扫描与导入失败写 `ImportState.errors`，不写 journal（`data/LibraryScanner.kt:49,296-306`、`data/LibraryRepository.kt:19-25`）。
- `ErrorJournal` 不是事件日志：不要用它记录进度、成功事件或每一个已捕获分支。
- `android.util.Log` 的内容不会进入用户复制报告；复制报告由本曲失败报告和 journal 最近五条组成。需要进入复制报告的固定错误码与类型必须写 journal，本曲音源失败走专用允许列表（见 Diagnostic Copy）。
- 仓库没有引入 Timber、Logger 或其他日志库；新代码沿用 journal 与现有三个固定 tag，不要为日志新增依赖。
- `config/detekt.yml` 只启用复杂度与宽泛异常捕获，spotless 只做格式，二者都不会发现日志泄露；提交前按本页检查清单人工核对。

## ErrorJournal

- `ErrorJournal` 的字段、容量（50，1–100）、类型回退、并发与隐私断言以[错误处理](./error-handling.md#recording-model)的 Recording Model 为准，本文件不重复。
- 只在外层业务边界记录一次，深层解析函数不重复记录，记录后给用户固定文案；边界分布见[错误处理](./error-handling.md#boundary-map)。
- 记录前先重抛 `CancellationException`（`LibraryStateHolder.kt:104-107`、`OnlineStateHolder.kt:91-94`）；`runCatching` 的 `onFailure` 同理（`PlaybackStateHolder.kt:277-281`）。
- 复用现有 `ErrorCode`；只有语义确实不重合才扩展枚举，因为固定代码是复制格式的一部分。
- `LIBRARY_SCAN`、`CACHE_MAINTENANCE` 目前没有记录点。扫描失败走 `ImportState.errors`，不要为了“补诊断”把含文件名的扫描消息抄进 journal 或 log。
- 现有记录点覆盖播放命令、在线曲库/队列/发现/红心、歌词读取/导入/预取、翻译/密钥/连接、本地写入、备份、统计、安装与 StrictMode；`MainActivity` 只在安装入口记录 `UPDATE_INSTALL`（`MainActivity.kt:36-39`）。组合函数只展示固定消息或触发复制，不自行记录异常。

## android.util.Log Scope

- 主源码只有 7 处 `android.util.Log` 调用和三个固定 tag（对 `app/src/main` 运行 `grep -rnE 'Log\.[iwedv]\('` 可核对）。
- 这些调用属于系统接入、后台任务和音频格式的现场证据；普通业务流程一律用 journal，因为 tag 越多越容易误带用户数据。

| tag | 级别 | 位置 | 用途 | 只允许写入 |
| --- | --- | --- | --- | --- |
| `AmiOriginOS` | `i` / `w` | `playback/OriginOsMediaNotification.kt:64,143,146` | vivo 自建音乐场景注册、原子岛 payload 附加、反射降级 | 固定结果、`SCENE` 常量；Throwable 仅限 `:146` 的反射降级 |
| `AmiUpdate` | `i` | `data/AppUpdates.kt:321` | 后台更新检查失败 | 固定字符串 `check_unavailable` |
| `AmiAudio` | `i` / `w` | `playback/PlaybackService.kt:281,318`、`data/NeteaseAccount.kt:535` | 解码输入格式、在线播放失败、在线音源档位 | 编解码/采样率/声道/错误码/异常类名/音质元数据 |

- tag 必须保持固定；不要把曲名、账号或请求内容拼进 tag，因为动态 tag 难以过滤，也直接泄露内容。

## Levels

- `Log.i` 只用于一次性或状态变化点的确认：OriginOS 注册与 payload 各用 `AtomicBoolean` 只报一次（`OriginOsMediaNotification.kt:58-64,143`），更新检查失败写固定码，每次音频输入格式变化写一行格式信息。不要用它打印每一步请求，因为高频日志没有诊断增量，却扩大泄露面。
- `Log.w` 用于可恢复降级或已映射为固定提示的失败：原子岛附加失败保留 MediaStyle（`OriginOsMediaNotification.kt:145-147`），在线播放失败映射为固定提示并记录错误码与 cause 类名（`PlaybackService.kt:310-323`）。
- Throwable 只允许出现在 `AmiOriginOS` 的反射降级（`OriginOsMediaNotification.kt:146`），因为该异常来自本机通知构建与反射调用，不来自网络或账号响应；网络、账号、文件、数据库异常不得把 Throwable 交给 `Log.w`，因为 message 与堆栈可能含签名 URL、路径或会话。
- 不使用 `Log.e`（当前 0 处）：已处理错误由 journal 承接，用户看到固定 UI 文案；`Log.e` 会绕过安全格式并留下堆栈。
- 主源码禁止 `Log.d` / `Log.v`（当前 0 处）；调试期临时日志在提交前删除，Debug 需要行为检查时用 StrictMode 而不是 verbose 日志。也不使用 `println`、`printStackTrace`、`System.out/err`（当前 0 处）。

## Allowed Fields

- journal 与 `Log` 允许记录：固定错误码、UTC 时间、异常简单类名、固定枚举或常量、音质与编解码元数据、数值状态码、存在性布尔值；这些字段不标识用户、文件或请求。
- `NeteaseAccount.kt:535` 的 `source=netease level=… codec=… bitrate=…` 是安全示例：`level` 只可能来自 `jyeffect/hires/lossless/exhigh/higher/standard` 白名单（或显示为 `unknown`），`codec` 只可能是 `flac/alac/wav/mp3/aac/m4a/unknown`，`bitrate` 是非负整数（缺省显示 `0`）（`data/NeteaseAudio.kt:40-52`）；这条日志不含歌曲 ID、URL、Cookie 或账号。
- `PlaybackService.kt:281-284` 的 Media3 格式字段（`sampleMimeType/sampleRate/channelCount/pcmEncoding`）同属非隐私元数据；`PlaybackService.kt:318-322` 只拼 `errorCode` 与 cause 的类名，不拼 `message`，因为 `PlaybackErrors.kt:10` 明确异常消息可能含签名 URL 或会话数据。
- 用户主动复制的本曲报告可包含公开数字歌曲 ID、固定路由/档位别名、数字状态码、音源 URL 是否存在（`present`/`none`）、试听/付费标记与 `csrf` 是否存在（`data/NeteaseAccount.kt:516-521`、`data/NeteaseAudio.kt:62-72`、`docs/PLAYBACK_FLOW.md:25`）。这是用户主动提供支持材料的例外，仍须排除 Cookie、播放地址、账号 ID 与密钥；该例外不得扩展到 journal 或 `Log`，journal 不写歌曲 ID，`Log` 不写任何请求数据。

## Forbidden Data

- 禁止异常 `message` 与堆栈：`PlaybackErrors.kt:10` 的注释说明异常消息可能含签名 URL 或会话数据，journal 设计也不保存它们。
- 禁止 URL、请求/响应体、HTTP header、JSON/HTML 原文：这些会直接暴露签名地址、Cookie 或账号内容。
- 禁止文件路径、SAF URI、曲名、歌手/专辑文本、歌词与播放队列等媒体内容；扫描器写入 `ImportState.errors` 的截断消息属于用户界面错误列表，不得复制到 journal 或 log。
- 禁止 Cookie、`MUSIC_U`、CSRF 值（允许记录是否存在）、API Key、Agent 令牌、账号 uid 或 `accountKey()`、密钥与签名材料（`docs/AGENT_BRIDGE.md:7,32`、`data/NeteaseAccount.kt:100-106`；备份白名单见 `docs/DATA_BACKUP.md:13`）。
- 禁止把诊断写入文件、上传、放入备份或通过 Agent 结果返回（`docs/DATA_BACKUP.md:13`、`docs/AGENT_BRIDGE.md:32`）；journal 仅驻内存，`copyPlaybackDiagnostics` 也只写系统剪贴板。
- 禁止输出原始 StrictMode 系统消息，因为它可能包含私有路径；监听器只调用 `record`（`data/AppDiagnostics.kt:19,27`）。
- 把 logcat 作为证据分享前先检查内容，因为系统日志可能带曲名、路径或其他应用信息（`docs/LOCAL_DEVELOPMENT.md:189`）。

## StrictMode

- StrictMode 只在 `BuildConfig.DEBUG` 下由 `AmiApplication.onCreate()` 调用（`AmiApplication.kt:21-24`）；release 以及 preview、cloudPreview、phonePreview、neteasePreview、musicPreview 都继承 release（`app/build.gradle.kts:35-75`），因此不启用。
- 线程策略检测磁盘读写与网络，VM 策略检测未关闭的 `Closable`/SQLite 对象（`data/AppDiagnostics.kt:11-30`）；两者都通过同步 `penaltyListener` 写入同一个 `ErrorJournal`，不打印原始系统消息。
- 看到 StrictMode 记录后应修边界或把 IO 移出主线程，不要通过关闭检查、扩大白名单或写入日志文件来“处理”。

## Diagnostic Copy

- 只有用户主动点击才复制：错误 Snackbar 的「复制诊断」（`ui/AmiApp.kt:167-178`）和播放页「… → 复制播放诊断」（`ui/PlayerScreen.kt:101,122,206-214`）；没有自动发送、后台任务或诊断面板（`docs/ENGINEERING.md:34`、`docs/PLAYBACK_FLOW.md:25`）。
- `ErrorJournal.recent(limit = 5)` 固定输出每行 `${UTC Instant} ${ErrorCode} ${异常类名}`（`core/ErrorJournal.kt:60-63`）；`copyPlaybackDiagnostics` 前置 AMI 版本、Android 版本/API、机型，再附本曲报告和最近五条（`ui/PlayerScreen.kt:296-310`）。
- 本曲失败报告只在当前在线歌曲存在本会话记录时出现；最多保留三首歌曲的记录，成功解析删除对应记录，登录/退出清空，读取时按 session 过滤（`data/NeteaseAccount.kt:35-42,121-122,134,516-528`、`data/CloudMusic.kt:620`）。
- 复制文本是允许列表拼装，不允许把原始异常、响应或 `message` 直接塞进 `report`（`ui/PlayerScreen.kt:295` 注释、`NeteaseAudio.kt:61`）。

## Forbidden Patterns

| 写法 | 为什么禁止 |
| --- | --- |
| `Log.d("AmiNet", url)` / `Log.v(TAG, body)` | 泄露 URL 或请求体，且 verbose/debug 不在发布诊断范围内。 |
| `Log.e(TAG, "failed", failure)` | 堆栈与 message 可能含签名地址、路径或会话；已处理错误应进 journal。 |
| `println(failure)` / `failure.printStackTrace()` | 输出无固定代码、不可控，且可能含私有数据。 |
| 把 `errors.recent()` 写文件或上传 | 违反仅内存、不采集、不备份的边界。 |
| 在备份或 Agent JSON 中加入诊断 | 会随用户文件或交换目录离开设备；备份白名单明确排除。 |
| 把曲名、账号 uid 或动态内容拼进 Log tag；把歌曲 ID 写进 journal/Log | 诊断不需要账号内容，动态 tag 也难以过滤；公开数字歌曲 ID 只允许出现在用户主动复制的本曲报告。 |
| 每个进度、帧或轮询写一条日志 | 增加开销与泄露面，违背不新增长期轮询的约束。 |
| Debug 日志“以后再删” | 主代码必须保持 0 处 `Log.d` / `Log.v`。 |

## Review Checklist

- [ ] 新增异常路径在外层业务边界调用 `AppDiagnostics.errors.record(code, failure)`，并先重抛取消？
- [ ] 复用了现有 `ErrorCode`，没有引入自由文本错误码？
- [ ] 没有把 Media3 播放失败、更新检查失败或扫描/导入失败误加进 journal？
- [ ] 新增 `Log.i/w` 属于三个固定 tag 之一，且只含允许字段？
- [ ] 避开异常 message、堆栈、URL、路径、曲名/文件名、Cookie、令牌与账号标识？
- [ ] 没有新增文件写入、上传、备份字段、轮询或自动复制？
- [ ] 用户可见复制仍只在用户点击时发生，journal 只附带最近五条？

## References

- [状态、检查与诊断](../../../docs/ENGINEERING.md)：状态边界、静态检查与私密诊断。
- [播放流程](../../../docs/PLAYBACK_FLOW.md)：在线音源失败、诊断记录与复制入口。
- [本地开发](../../../docs/LOCAL_DEVELOPMENT.md)：真机/模拟器日志采集与分享边界。
- [本地导入与在线账号](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md)：数据边界与账号隔离。
- [备份恢复](../../../docs/DATA_BACKUP.md)：备份白名单与不导出内容。
- [产品约束](../../../docs/PRODUCT_CONSTRAINTS.md)：必要诊断只在用户明确复制时提供。
- [错误处理](./error-handling.md)：ErrorJournal 边界、取消传播与 UI 提示。
