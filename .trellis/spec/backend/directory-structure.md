# Directory Structure

> 仓库边界以 [AGENTS.md](../../../AGENTS.md) 和 [Windows 与共享模块](../../../docs/WINDOWS.md) 为准。下文的 Android 包示例最初取自 `98f3d5f`，查找已共享的类型时同时检查 `:shared`。

## Repository Shape

- `settings.gradle.kts` 包含 `:app`、`:shared` 和 `:desktop`。Android 与 Windows 分别装配播放器、UI、文件访问、凭据及系统回调，共享代码不依赖客户端。
- 与平台无关的业务规则和契约放在 `shared/src/commonMain`，JDK、JSON 及 JVM 平台实现放在 `shared/src/jvmCommonMain`。规则测试放在 `commonTest`，用 `:shared:testAndroidHostTest` 和 `:shared:desktopTest` 核对两端。
- `SceneController` 和 `data/SceneCodec` 由两个 JVM 目标共享。按钮 UI、账号访问、文件落盘和播放适配由各端实现。详见[听歌按钮](desktop-assistant-buttons.md)。
- Windows 的窗口、快捷键、曲库与系统适配放在 `desktop/src/main`。Windows SDK 媒体会话包装位于 `desktop/src/windows`，仅传递系统事件和指定的播放状态。应用层在 Kotlin 中核对队列修订、当前条目和会话生命周期。
- 接力只在本机查找已有曲目。接力码使用分轨内的相对进度，不能带入设备路径、账号票据或外部地址。接力码在助手记录和工具参数之外传递，必须由接收端确认曲目和队列影响后才播放。
- Android 主源码在 `app/src/main/java/com/longzhousz/ami/`，包名与 `app/build.gradle.kts:7` 的 `namespace` 一致；Activity、Application 直接放在包根。新业务代码放 `app/src/main`，不要复制到变体源集。
- 变体源集目前以清单覆盖为主：`app/src/preview`、`musicPreview`、`phonePreview`、`neteasePreview`、`cloudPreview` 各只有 `AndroidManifest.xml`；`app/src/debug` 另有自己的 `AndroidManifest.xml`（声明测试夹具 `FixtureDocumentsProvider`，并把 `usesCleartextTraffic` 覆盖为 true，仅 debug）和 `java/FixtureDocumentsProvider.kt`。安装权限等变体差异写对应清单，不要扩散到 `main`。
- 构建必须用仓库自带 Wrapper（JDK 21 / Gradle 9.6.0 / AGP 9.4.1，见根 `build.gradle.kts:2`、`gradle/wrapper/gradle-wrapper.properties` 与 [本地开发](../../../docs/LOCAL_DEVELOPMENT.md)），IDE 打开仓库根目录而不是 `app/`。
- 非源码目录各有用途：`docs/` 当前说明、`config/` detekt 配置与基线、`design/` 图标源图、`qa/` UI 树助手、`tools/` 外部工具、`artifacts/` 本机证据；`artifacts/` 已被 `.gitignore:9` 忽略，分析产物不要提交。
- `app/build/`、根 `build/`、`.gradle/`、`.kotlin/`、`local.properties`、`*.jks` 与 `*.keystore` 都不属于源码，不能作为参照或提交（`.gitignore:1-6`）。
- 有两组同名文件容易放错层：`core/CloudMusic.kt` 只放 `CloudConnection`（`:8`）、`CloudPlaylist`、`CloudTrack`（`:152`）、`CloudLikes`（`:197`）、`isCloudSong()`（`:225`）等模型与判定；`data/CloudMusic.kt`（`:29`）才做登录、请求、缓存、队列和音源解析。`core/AppUpdate.kt` 只做版本比较与 JSON 解析；`data/AppUpdates.kt` 才做下载、校验和 Worker。网络与账号行为不要写进 `core/`。

主包结构：

- `AmiApplication.kt`：进程装配与单例。
- `MainActivity.kt`、`NeteaseLoginActivity.kt`、`PhonePlayerActivity.kt`：Activity 入口。
- `AmiViewModel.kt`、`PhoneMusicViewModel.kt`：ViewModel。
- `PlaybackStateHolder.kt`、`LibraryStateHolder.kt`、`OnlineStateHolder.kt`：三个状态持有者。
- `core/`：纯 Kotlin/JVM 模型、协议、解析、统计。
- `data/`：SQLite、SAF、网络、缓存、备份、WorkManager。
- `playback/`：Media3 服务、会话、通知、渐弱。
- `ui/`：Compose 页面、组件、主题、玻璃材质。

## Package Responsibilities

| 包 | 职责 | 可以依赖 | 不得依赖 |
| --- | --- | --- | --- |
| `core/` | `Song`/`Album`（`core/Models.kt:7`）、`LibrarySnapshot`（`core/LibrarySnapshot.kt:12`）、`PlaybackSnapshot`、CUE/NCM/网易云协议/逐字歌词解析（`core/Cue.kt`、`core/NcmDecoder.kt`、`core/NeteaseWeb.kt`、`core/WordLyrics.kt`）、听歌统计口径（`core/ListeningStats.kt:77` 的 `Song.listeningTrack()`）。 | Kotlin/JVM（`java.*`）、`org.json`、`kotlinx.collections.immutable`、`androidx.compose.runtime.Immutable` 注解。 | `android.*`、`Context`/`Uri`/SQLite、`data/`、`playback/`、`ui/`、根包。 |
| `data/` | SQLite（`data/LibraryDatabase.kt:31`）、SAF 扫描（`data/LibraryScanner.kt:28`）、仓库门面（`data/LibraryRepository.kt:27`）、网易云网络与账号（`data/CloudMusic.kt:29`、`NeteaseAccount`/`Transport`/`Audio`/`Likes`）、缓存、备份、Agent、WorkManager。 | `android.*`、AndroidX Work/Core、`kotlinx.coroutines`、`core/`、`org.json`、`java.net`/`java.time`/`java.security`。 | `ui/`；除既有进程单例读取与 `AgentActions` 外，不新增对根包或 `playback/` 的反向依赖。 |
| `playback/` | Media3 服务与会话（`playback/PlaybackService.kt:96`）、播放器连接（`playback/PlayerConnection.kt:53`）、渐弱暂停、OriginOS 通知、手机随播（`PhoneSession.kt:22` 的 `PhoneMediaAccess`）。 | Media3/android、`core/`、`data/` 的公开类型（`CloudMusic`、网络错误类型）、根包的 `AmiApplication`/`MainActivity`/`R`。 | Compose 页面、`ui/`。 |
| `ui/` | 根组合与路由（`ui/AmiApp.kt:61`）、各 `*Screen`、共享控件、主题、液态玻璃（`ui/LiquidGlass.kt:169`）、动效。 | `AmiViewModel`、`core/` 模型、`playback.PlaybackState`/`PlayerConnection`/`PlayMode`、`data/` 的现有入口（`CloudMusic`、`ListeningStatsStore`、`AppUpdates` 等窄接口；`LibraryRepository` 是宽门面，仅限 Dependency Direction 列出的既有页面使用）。 | 新增直接 `prefs.edit()`、`MutableStateFlow`、直接打开 SQLite 或调度 WorkManager；现有例外见下节。 |
| 根包 | 进程装配：`AmiApplication`、三个 Activity、`AmiViewModel`、三个 StateHolder、`PhoneMusicViewModel`。 | 所有内部包。 | 在 Activity 里实现业务规则；Activity 只做入口和系统交互。 |

## Dependency Direction

- 主方向是 `core ← data ← playback`：`core` 无任何内部包依赖，`data` 提供数据与网络能力，`playback` 消费两者。
- `ui` 依赖根包的 `AmiViewModel`、`core` 模型、`playback` 的只读状态和若干 `data` 窄接口。它不是新的持久化层：不要新增 UI 直接写 SQLite、写偏好或调度 WorkManager 的代码。
- 根包与 `ui` 在包级别互相引用：`MainActivity` 挂载 `ui.AmiApp`，`ui` 接收 `AmiViewModel`；这是入口装配，不是把逻辑塞进 Activity 的理由。
- 既有反向引用必须按实际情况看，不能概括成只有 Worker：`data/` 对根包的反向引用包括 `ImportWorker.kt:23`、`OnlineCacheWorker.kt:23`、`AppUpdates.kt:316`（读取 `AmiApplication` 单例）、`CloudMusic.kt:40`；`data/AgentActions.kt:3-4`、`:10` 还引用两个 StateHolder 和 `playback.PlayMode`；`CloudMusic.kt:37` 与 `PhoneLyrics.kt:81` 只引用 `BuildConfig`，不是单例读取。`playback/` 引用根包的 `AmiApplication`、`MainActivity`（`PlaybackService.kt:22-23`）和 `R`（`OriginOsMediaNotification.kt:15`）。新代码不得扩大这类反向引用。
- 现有 UI 已直接使用 `data`：`SettingsScreen.kt:54` 持有 `model.repository`，`:96`/`:183` 直接读 `repo.db`，`:227` 调 `setAudioCacheLimit()`，`:289` 调 `scan()`，`:381` 调 `forgetRoot()`；`ListeningStatsScreen.kt:43` 接收 `ListeningStatsStore`，`:383` 调 `store.clear()`。这些是历史例外，不是“只读门面”；新页面优先走 `AmiViewModel`/StateHolder 意图方法。
- `core` 不 import `android.*`；唯一 AndroidX 引用是 `LibrarySnapshot.kt:3` 的 `@Immutable` 注解。它使用 `org.json`，JVM 测试由 `testImplementation("org.json:json:20240303")` 提供（`app/build.gradle.kts:98`），因此解析、协议和统计可以直接在 JVM 单测中验证。

## Placement Decision Table

| 新代码 | 放置位置 | 规则与理由 |
| --- | --- | --- |
| 新页面 | `ui/XxxScreen.kt` | 入口按页面需要接收 `AmiViewModel` 或窄状态/回调：`SettingsScreen.kt:44` 接 `AmiViewModel`，`LocalLibraryScreen.kt:51` 接 `LibrarySnapshot`，`ListeningStatsScreen.kt:43` 接 `ListeningStatsStore`。由 `ui/AmiApp.kt:61` 的 `AmiApp` 统一路由，在 `AnimatedContent`（`:234`）的 `destination.page` 分支（如 `:258`）接入；新页面优先只收集状态并下发意图。 |
| 新共享组件 | `ui/Components.kt`，玻璃控件放 `ui/LiquidGlass.kt` | 复用 `GlassSurface`、`GlassDropdownMenu`、`GlassAlertDialog`（`LiquidGlass.kt:169`、`:237`、`:180`），避免每个页面各造一套材质。 |
| 新持久化 | `data/LibraryDatabase.kt` 加表/迁移，或 `data/*Store` 包装后由 `LibraryRepository` 暴露（`LibraryRepository.kt:48-50`） | SQL 与事务只留在 `data`；UI 或 StateHolder 直接开 SQLite 会绕过单一写入者和迁移路径。 |
| 新网络请求 | 网易云走 `data/NeteaseTransport.kt`/`NeteaseAccount.kt`，由 `data/CloudMusic.kt` 收口；翻译走 `data/TranslationClient.kt`/`DeepSeekApi.kt` | Cookie、会话、错误映射和账号隔离都在这些边界内，散落的 `HttpURLConnection` 会泄露凭据或漏掉重试策略；`core/NeteaseWeb.kt` 只放协议纯函数。 |
| 新后台任务 | `data/` 下的 CoroutineWorker（参照 `ImportWorker.kt:19`、`OnlineCacheWorker.kt:17`、`AppUpdates.kt:309`） | 只有必须脱离页面的长任务才进 WorkManager，并由仓库/持有者调度；不要新增周期轮询。 |
| 新解析器/格式 | `core/` 的纯函数或类，配套 `app/src/test` | 无 `Context` 才能快速跑 JVM 测试，并被扫描、播放和导入共用。 |
| 新统计口径 | 聚合与 key 放 `core/ListeningStats.kt`（key 见 `:77`），落库放 `data/ListeningStatsStore.kt`（`:51`） | 统计口径必须与播放恢复、导入路径共用同一 key 规则，不能各算一套。 |
| 新共享状态 | 根包新建或扩展 StateHolder，`AmiViewModel` 增加转发/意图方法 | 持久化与内存状态由同一个持有者更新，UI 只读 `StateFlow`。 |
| 新测试 | 纯逻辑放 `app/src/test`，需要 Android API/Compose/Media3 播放器才放 `app/src/androidTest` | 测试位置决定它能用什么夹具，见下节。 |

## State Architecture

- `AmiViewModel` 是页面协调入口和工厂兼容层：它创建 `PlaybackStateHolder`、`OnlineStateHolder`、`LibraryStateHolder`（`AmiViewModel.kt:29-31`），并把页面意图转发给对应持有者。
- `PlaybackStateHolder` 管播放器连接、当前曲目投影、歌词/翻译与翻译设置；`currentSong` 只按当前播放 ID 合成（`PlaybackStateHolder.kt:69-72`），根组合不订阅整份在线 catalog（[开发约束](../../../docs/ENGINEERING.md)）。
- `LibraryStateHolder` 管本地写入、歌词关联、Agent 请求与手动备份恢复（`LibraryStateHolder.kt:29`、`:47`、`:168`、`:175`）；备份与扫描共用 `repository.importLock`（`:103`）。
- `OnlineStateHolder` 管在线曲库刷新、分页、推荐队列、红心和账号切换（`OnlineStateHolder.kt:27`、`:68`、`:180`、`:107`）；旧会话结果不得写入新账号，`likesSession` 的检查在 `:39`、`:273`。
- 对外状态一律 `private val _x = MutableStateFlow(...)` + `val x = _x.asStateFlow()`（`AmiViewModel.kt:25-28`、`OnlineStateHolder.kt:40-46`）；界面用 `collectAsStateWithLifecycle()` 读取。
- 意图方法同时更新持久化和内存值：`setTheme` 先写 `prefs` 再改 `_theme`（`AmiViewModel.kt:55-62`），`OnlineStateHolder.selectAlbumOrder` 同样先写偏好再改流（`:124-133`）。界面不得直接写偏好，原因就是避免两份状态分叉。
- UI 目前没有直接创建 `MutableStateFlow` 或调用 `prefs.edit()`；`AmiApp.kt:283` 直接读取一次初始统计尺度。但 `SettingsScreen` 会通过 `LibraryRepository` 的窄方法写设置、调度扫描，`ListeningStatsScreen` 会调用 `store.clear()`；这些是既有例外，新代码优先走意图方法。
- 协程取消必须继续抛出：`catch (cancelled: CancellationException) { throw cancelled }`（`LibraryStateHolder.kt:104-106`）；吞掉取消会把“停止导入”误报成失败。
- 异步结果按歌曲、访问轮次或账号隔离：`PlaybackStateHolder` 的 `translationEpoch`（`:63`、`:109`）和 `OnlineStateHolder` 的 `likesSession`（`:39`、`:273`），否则迟到结果会覆盖新状态。

## Naming Conventions

- 主入口文件与主声明同名：`AmiViewModel.kt`、`LibraryStateHolder.kt`、`ImportWorker.kt`、`SettingsScreen.kt`。一个文件可以放同主题的辅助类型或 Composable，例如 `PlayerConnection.kt` 同时有 `PlayMode`/`PlaybackState`，`AppUpdates.kt` 同时有 `AppUpdateWorker`；不要为小类型硬拆文件。
- `*StateHolder` 只用于根包的三个状态持有者；`*ViewModel` 只保留 `AmiViewModel` 与 `PhoneMusicViewModel`，不要再造第四层状态包装。
- `*Worker` 指 WorkManager 后台任务，全部在 `data/`（`ImportWorker`、`OnlineCacheWorker`、`AppUpdateWorker`）；普通协程任务不要用这个后缀。
- `*Store` 指持久化适配器（`PlaybackStore`、`LyricStore`、`SecretStore`、`ListeningStatsStore`），不是 Compose 状态容器；`*Client` 指出站网络边界（`TranslationClient`）。
- `*Screen` 是页面入口 Composable（`ui/SettingsScreen.kt:44`、`ui/PlayerScreen.kt:75`）；`*Dialog` 是对话框（`ui/ReorderDialog.kt:33`、`ui/TranslationModelDialog.kt:18`）；`*Sheet` 是底部弹层（`ui/PlaybackQueueSheet.kt:23`）。`core/Cue.kt` 的 `CueSheet` 是数据模型，不是 UI。
- `*Activity` 放在根包并注册到 `app/src/main/AndroidManifest.xml:27`、`:38`、`:39`；`*Service` 放 `playback/` 并由清单声明：`PhoneMediaAccess` 是 `NotificationListenerService`（`:40`），`PlaybackService` 是 Media3 服务（`:47`）。
- 测试类统一 `*Test`，仪器测试辅助夹具用 `*Fixture` 或明确的 Runner 名（`LegacyLibraryFixture`、`RecoverySeedInstrumentation`）。
- 用户可见文案优先放 `res/values/strings.xml`；当前该文件已有 94 条字符串资源、主源码共 105 处 `R.string` 引用，但仍有大量硬编码中文，迁移未完成，不能宣称已有完整英文界面。
- 格式化沿用 `.editorconfig`：UTF-8、LF、四空格、160 字符目标；`max-line-length` 规则本身在 `.editorconfig:18` 关闭，SQL/协议/资源不要硬截断。Compose/协程/断言 DSL 的通配导入是既有例外（`:16`），不要手工“清理”。

## Test Layout

| 位置 | 覆盖内容 | 真实示例 | 边界 |
| --- | --- | --- | --- |
| `app/src/test/`（JVM） | 纯模型、协议、解析、统计、歌词、路由规则；不创建 `Context`、`Uri`、SQLite 或 Media3 播放器。 | `core/MusicCoreTest.kt:11`、`core/FavoritesRoutingTest.kt:7`、`data/AgentProtocolTest.kt:12`、`data/NeteaseAudioTest.kt:7`、`playback/PlaybackErrorsTest.kt:9`。 | `unitTests.isReturnDefaultValues = true`（`app/build.gradle.kts:78`）只用于让 android.jar 桩返回默认值；`PlaybackErrorsTest` 只引用 Media3 的 `PlaybackException` 类型，不能把 android.jar 的默认值当成 Android 行为已验证。 |
| `app/src/androidTest/`（仪器） | 数据库事务与迁移、SAF 夹具、扫描、备份合并、在线 HTTP 夹具、缓存、Compose 界面、Media3 服务。 | `ScannerIntegrationTest.kt:16`、`IncrementalScanTest.kt:15`、`data/PersonalDataBackupTest.kt:18`、`data/OnlineLibraryTest.kt:66`、`InterfaceTest.kt:61`。 | 完整套件会重建夹具曲库并操作播放，只能在专用模拟器或独立测试安装运行，不要放到日常安装（[本地开发](../../../docs/LOCAL_DEVELOPMENT.md)）。 |
| `app/src/androidTest/assets/` | 合成音频夹具。 | `qa-96k-24bit.flac` 是六秒生成信号，用于高分辨率 FLAC 解码/seek。 | 不含音乐或个人媒体；模拟器解码不能证明真机听感。 |
| `data/LegacyLibraryFixture.kt:7` | 真实旧 schema 的迁移夹具。 | `legacyLibrary()` 直接建旧表再升级。 | 不能用“新建数据库”冒充旧版本迁移。 |

## Worked Examples

1. **本地收藏**：`ui/AmiApp.kt:248` 把 `onFavorite = model::favorite` 传给列表，`LocalLibraryScreen.kt:181` 的歌行点击后调用；`AmiViewModel.kt:135-137` 按 `isCloudSong()` 分流到 `LibraryStateHolder.favorite`（`:175`），再落到 `LibraryRepository.favorite`（`data/LibraryRepository.kt:151`）和 `LibraryDatabase`；结果通过 `repository.library` 的不可变快照回到界面。
2. **在线曲库刷新**：`OnlineStateHolder.refreshOnlinePlaylists()`（`:68`）启动独立 job，调用 `CloudMusic.playlists()`（`data/CloudMusic.kt:247`）→ `NeteaseAccount`/`NeteaseTransport`；只更新 `_onlineLibrary`，不触碰本地 `songs`。
3. **播放链路**：`PlaybackStateHolder` 持有 `PlayerConnection`（`:45`），系统媒体入口由 `playback/PlaybackService.kt:96` 的 `MediaLibraryService` 提供；服务恢复队列时使用 `repository.db.playbackSongs(...) + repository.cloud.restore(...)`（`:387`），界面只读播放状态，不直接操作 ExoPlayer。

## Placement Rules

- 不加新模块、DI 框架、数据库或网络库：现有手写 SQLite、Media3、WorkManager 和 `HttpURLConnection` 已覆盖当前任务，新增依赖要同时改工具链和验证范围（[AGENTS.md](../../../AGENTS.md)）。
- `core` 出现 `Context`/`Uri`/`android.*` 就说明它放错了层；这类逻辑属于 `data`，否则 JVM 测试会退化成仪器测试。
- 在线/账号行为（登录、红心、曲库、缓存、队列）只放 `data/`；`core/NeteaseWeb.kt` 是 cookie/协议纯函数，不发 HTTP。本地与云端收藏按 `isCloudSong()` 分流（`AmiViewModel.kt:135-137`）。
- 新增持久化必须进 `data/LibraryDatabase.kt` 的 schema/升级路径；在线歌单、红心和缓存不得写 `songs` 或 `lyric_overrides`（[本地导入与在线账号](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md) 第 8 节不变量 2）。
- `data` 不得 import `ui`；`ui` 不得新增直接持有 `LibraryDatabase`、调用 `WorkManager` 或直接写 `SharedPreferences` 的代码。现有 `SettingsScreen` 对 `repo.db` 的只读查询和窄方法调用是历史例外，新页面走 `AmiViewModel`/StateHolder。
- 新状态先在根包找对应持有者，再暴露只读 `StateFlow` 和意图方法；直接在 Composable 里改内存或偏好会绕过取消、账号隔离和持久化顺序。
- 新后台任务先确认必须活过页面；能跟随现有 `repository.scope`（`data/LibraryRepository.kt:47`）完成的，不要引入新的 WorkManager 任务或轮询。
- 新增 Activity/Service 必须注册到 `app/src/main/AndroidManifest.xml`；只有特定构建需要的权限/组件放对应变体清单（如 `app/src/musicPreview/AndroidManifest.xml` 的 `REQUEST_INSTALL_PACKAGES`），不要扩散到其他构建类型。
- 新用户可见文案写进 `strings.xml`；迁移期间允许旧硬编码继续存在，但新代码不要增加硬编码。

## References

- [AGENTS.md](../../../AGENTS.md)：协作、交付与真机验证约定。
- [docs/ENGINEERING.md](../../../docs/ENGINEERING.md)：三个持有者的状态边界、格式/静态检查、私密诊断。
- [docs/LOCAL_IMPORT_CLOUD_MAP.md](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md)：本地与在线的数据边界、代码地图、第 8 节不变量。
- [docs/LOCAL_DEVELOPMENT.md](../../../docs/LOCAL_DEVELOPMENT.md)：工具链、构建、模拟器/真机与夹具边界。
- [docs/PRODUCT_CONSTRAINTS.md](../../../docs/PRODUCT_CONSTRAINTS.md)、[docs/UI_DESIGN.md](../../../docs/UI_DESIGN.md)：长期取舍与界面复用规则。
- [docs/PLAYBACK_FLOW.md](../../../docs/PLAYBACK_FLOW.md)、[docs/DATA_BACKUP.md](../../../docs/DATA_BACKUP.md)、[docs/AGENT_BRIDGE.md](../../../docs/AGENT_BRIDGE.md)、[docs/LOCAL_HANDOFF.md](../../../docs/LOCAL_HANDOFF.md)：专题行为与当前验证范围。
