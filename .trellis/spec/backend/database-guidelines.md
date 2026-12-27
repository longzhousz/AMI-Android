# Database Guidelines

> 供 trellis-implement / trellis-check 在改动 data 层前加载。只记录当前代码可验证的做法；完整数据边界见 [本地导入与在线账号](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md)，备份格式见 [备份恢复](../../../docs/DATA_BACKUP.md)。
>
> 下文未写目录的 `Xxx.kt:行` 均位于 `app/src/main/java/com/longzhousz/ami/` 对应包内，行号会随代码移动。项目有两份 `CloudMusic.kt`：在线模型与 `isCloudSong()` 在 `core/CloudMusic.kt`，在线队列与账号过滤在 `data/CloudMusic.kt`。

## Windows 曲库

- [`Library.kt`](../../../desktop/src/main/kotlin/com/longzhousz/ami/desktop/Library.kt) 维护独立的 `library.sqlite3`。在事务内检查 `PRAGMA user_version`，当前为 2。v1 迁移只增加 `songs.scan_stamp`，旧行第一次重扫时建立标记。不支持的高版本须保留原库。
- 串行写线程读取目录及标记。遍历目录、解析标签与 CUE 时让出写线程，成功后一次事务提交变化。目录无法访问时保留原快照。处理 Windows 短路径、已断开的磁盘和目录别名时，同时覆盖新增、重扫和移除。
- 歌单快照同时提供名称与 ID 的对应关系。保存的按钮按数据库 ID 读取歌单，同名重建不能改变旧按钮。按钮存储规则见[桌面助手与听歌按钮](desktop-assistant-buttons.md)。
- 保留个人记录和歌单条目。暂时离线的歌曲可以从播放列表视图中隐藏，恢复文件后仍应可匹配。参考 `desktop/src/test` 的 `LibraryTest`。

## Android Storage Map

应用没有服务端；生产环境只有一个长期曲库数据库，另外两类 SQLite 文件（在线缓存、恢复暂存）都可丢弃或临时使用。

| 存储 | 实现 | 文件 | 用途 |
| --- | --- | --- | --- |
| 曲库库 | `LibraryDatabase : SQLiteOpenHelper`，版本 8 | 默认 `ami.sqlite3` | 曲库、歌词、扫描缓存、播放队列、译文、操作日志、听歌统计、备份链接、本地歌单 |
| 在线音频库 | `OnlineAudioCache : SQLiteOpenHelper`，版本 1（`OnlineAudioCache.kt:18-24`） | `noBackupFilesDir/online-audio.db`；音频在 `cacheDir/online-audio` | 可重建的在线缓存元数据、账号 scope、收听与淘汰时间 |
| 恢复暂存库 | `SQLiteDatabase.openOrCreateDatabase`（`PersonalDataBackup.kt:108-109`） | `cacheDir/ami-restore-*.db` | 单次恢复的流式解析、校验与合并；结束必删 |
| 旧在线队列 | 兼容读取的 JSON | `noBackupFilesDir/netease-queue.json` | schema 7 及更早版本的在线曲目和账号归属 |
| 在线封面 | 文件缓存 | `cacheDir/OnlineArtwork`（`OnlineArtworkCache.kt:33`） | 按需下载的封面字节；按小时节流清理，超过 7 天删除（`OnlineArtworkCache.kt:197-211`） |
| 偏好 | SharedPreferences `ami` | 应用私有 | 根目录授权、主题、风格、缓存上限、统计周期、翻译模型、Agent 授权、旧播放队列回退与 repeat/shuffle 兼容 |
| 凭据 | `SecretStore`（Android Keystore AES-GCM，`SecretStore.kt:12-15`） | `noBackupFilesDir/<name>.enc` | 网易云会话（`netease-account`/`netease-connection`）、DeepSeek Key（`deepseek`）、Agent 令牌（`agent-bridge`）；密文排除备份，AES 密钥不出 Keystore |

- `ListeningStatsStore`、`PlaybackStore`、`LyricStore` 都没有自己的 SQLiteOpenHelper，全部复用 `LibraryRepository.db`（`LibraryRepository.kt:38-50`）；新增功能也走这个实例，避免多连接绕过 `@Synchronized` 与事务。
- `OnlineAudioCache` 是唯一的第二个 SQLiteOpenHelper，只存可重新下载的内容；`switchAccount()` 会清空它（`OnlineAudioCache.kt:66-82`），其 `onUpgrade` 目前为空（`OnlineAudioCache.kt:52-56`），改 schema 必须先加版本分支。原因：在线副本可重建，曲库不可。
- `PersonalDataBackup` 的暂存库只服务于一次恢复，`RestoreData.close()` 负责关闭并删除（`PersonalDataBackup.kt:290-293`）；不要把它变成长驻的第二数据库。原因：恢复暂存只是本次解析产物。
- 播放检查点以 SQLite 为首选，旧 `SharedPreferences` 队列只在缺少 SQLite 快照时读取。新的检查点经重读后再清理旧队列键。`repeat` 和 `shuffle` 仍在模式变化时镜像到偏好。

## Schema and Naming

- 表名、列名用 snake_case；关联列沿用实体名（`song_id`、`music_id`），缓存键用 `cache_key`，单行表用 `singleton`。原因：手写 SQL、备份白名单与迁移都依赖固定名称。
- 布尔存 INTEGER 0/1（`favorite`、`shuffle`、`has_lyrics`），时间存 epoch 毫秒（`imported_at`、`time`），按日统计存 epoch day（`day`、`first_day`）。原因：SQLite 没有布尔类型，整数比较与排序最稳定。
- 核心表如下；新增表先判断是否真的需要独立表，不要把缓存或临时状态塞进 `songs`。原因：用户数据只有一套，缓存不应混入曲库。

| 表 | 用途 | 关键约束 |
| --- | --- | --- |
| `songs` | 本地曲库：路径、元数据、收藏、手排曲序、导入时间、`netease_id` | 主键 `id`；只存本地歌 |
| `scan_cache` | 扫描增量指纹、生成的 ID 与产物 | `cache_key` 主键；JSON 数组文本，可重建 |
| `song_lyrics` | 扫描到的同名 LRC | `song_id` 主键，`ON DELETE CASCADE` |
| `lyric_overrides` | 手动关联歌词 | 优先级最高；`ON DELETE CASCADE` |
| `netease_lyrics` | 按数字文件名 `music_id` 导入的歌词缓存（本地 LRC 或备份恢复） | 无外键，只按 ID 关联 |
| `translations` | 按缓存键保存的译文 | `cache_key` 主键；只由显式翻译或备份导入写入 |
| `playback_queue` | 当前活动队列及顺序 | `position` 主键；可含 `netease:`；故意无外键 |
| `playback_checkpoint` | 当前索引、位置、循环、随机 | `singleton=1` 单行 |
| `playback_online_queue` | 已采用的在线曲目、账号归属和 FM | `singleton=1` 单行，BLOB 最多 2,000,000 字节，空 BLOB 表示已清除 |
| `actions` | 用户／Agent 操作审计 | 只保留最近 200 条（`LibraryDatabase.kt:569`） |
| `backup_song_links` | 备份匹配指纹、待应用收藏与歌词 | `reference` 主键；`applied_to` 标记已应用 |
| `local_playlists`、`local_playlist_items` | 本地歌单、顺序、删除记录 | 歌单 UUID。成员持有备份关联，源曲目缺失时保持顺序 |
| `local_playlist_selection`、`local_playlist_requests` | 常用歌单选择与最近写入回执 | 仅保存在本机，最多保存 512 条成功写入的回执 |
| `listening_*` | 统计曲目、日／小时计数、来源与状态 | 不挂 `songs` 外键 |

- `Song.primaryArtistId`/`primaryArtistName`/`albumId` 只存在于内存模型（`Models.kt:33-35`），不是 `songs` 列；不要为了字段对齐随手加列。原因：在线字段不属于本地曲库 schema。
- `songs.lyrics`/`lyric_translated` 仅为旧 schema 保留，新写入为空，实际歌词在 `song_lyrics`/`lyric_overrides`/`netease_lyrics`。新代码不要直接写这两列；读整首歌词用 `songLyrics()`。原因：版本 4 迁移选择搬移数据而不是删列。
- `netease_lyrics` 的写者只有歌词文件夹导入（`LyricImporter`，数字文件名）和备份恢复（`BackupMerge`）；在线播放歌词只进 `data/CloudMusic` 的内存缓存。原因：歌词网络结果不落库，重扫不能覆盖手动关联。
- 索引按查询命名：`songs_import_order`、`songs_netease_id`、`lyric_overrides_summary`、`netease_lyrics_summary`、`backup_song_links_match`；歌词 JOIN 显式 `INDEXED BY` 摘要索引（`LibraryDatabase.kt:134-135`、`:189-190`）。原因：歌词正文很大，摘要索引避免回表。
- 表定义可以像 `createListeningTables()` / `createBackupLinks()` 一样放在功能文件里，但必须同时由 `LibraryDatabase.onCreate()` 和对应 `onUpgrade` 分支调用（`LibraryDatabase.kt:55-59`、`:74-76`）。原因：新装与升级必须得到同一 schema。
- `onConfigure` 开启外键约束，构造时开启 WAL（`LibraryDatabase.kt:35-41`）；新增关系表应显式声明 `REFERENCES`，但只为真正拥有生命周期的子表使用级联。原因：外键约束是级联删除的前提，WAL 在 helper 构造时启用。

## Migrations

- 当前版本 8。`onUpgrade` 增量增加歌词列、性能表、懒加载歌词、统计表、备份链接、本地歌单和在线播放检查点。唯一不是 `<` 判定的是 `if (oldVersion == 5) migrateListeningOrigins(db)`（`LibraryDatabase.kt:62-77`）。从 4 直接升到 6 或 7 时，`<5` 建出的统计表已带 `origin INTEGER NOT NULL DEFAULT 1`，不会再执行来源迁移。
- 新 schema 变更必须提升版本并追加新分支，不改已发布分支；已安装用户只会执行自己缺少的那些分支。原因：版本分支是单向的，改写旧分支不会在已安装设备重跑。
- 迁移以 `ALTER TABLE ADD COLUMN`、`CREATE TABLE`、`CREATE INDEX` 为主；搬移数据只做 `INSERT ... SELECT`/`UPDATE`，不删用户表。原因：每一步都必须能在旧数据上原地完成。
- 对已有表用 `ALTER TABLE ADD COLUMN` 新增 NOT NULL 列必须给默认值（如 `has_lyrics INTEGER NOT NULL DEFAULT 0`，`LibraryDatabase.kt:93`）；新建表的 NOT NULL 列不需要。原因：旧数据必须可继续读出。
- 不删除、不重建用户表，不清空用户字段。当前代码没有 `onDowngrade`，也没有“检测到异常就删库重建”的兜底；核对历史也没有删除 `songs` 的迁移。原因：用户曲库、收藏、歌词和统计只存在这个库。
- `migrateListeningOrigins()` 是唯一重建式迁移：新建来源与计数表、`INSERT ... SELECT` 旧数据，最后只 DROP `_v5` 临时表（`ListeningStatsStore.kt:39-48`）。只有约束变更无法原地 ALTER 时才可仿照；当前实现先建新表再删临时表，没有额外校验步骤。
- 大表迁移分批执行；schema 4 把歌词从 `songs` 搬到 `song_lyrics` 时每批 128 行，并复用已释放页而不是复制整库（`LibraryDatabase.kt:96-108`）。
- 升级行为要有旧版本夹具测试；现有仪器测试例子：`NeteaseImportTest.upgradingExistingVersionOneDatabasePreservesFavoritesOrderLyricsAndTranslations`、`ListeningStatsStoreTest.realVersionFourUpgradePreservesFavoritesQueueLyricsAndTranslation`、`PlaybackStoreTest.versionTwoUpgradePreservesSongsFavoritesAndTranslations`（均在 `app/src/androidTest`）。
- 新增可备份表或列时，必须同时更新 `PersonalDataBackup.tables`、`mergePersonalData()`／`validateStage()` 和 [DATA_BACKUP.md](../../../docs/DATA_BACKUP.md)。原因：导出白名单、暂存校验和合并逻辑是三份独立清单，漏改会在恢复时丢数据或拒绝文件。

## Transactions and Batching

- 多语句写入统一用 `LibraryDatabase.transaction {}`（`LibraryDatabase.kt:525-535`）：`beginTransaction`、全部成功才 `setTransactionSuccessful`、`finally` 中 `endTransaction`。
- 少量旧代码直接写同一结构（`reorder()`，`LibraryDatabase.kt:425-434`）；新增代码优先复用 helper，不复制模板。
- 扫描按 64 首或约 100 万字符歌词 flush；一个事务内完成 `upsert`、CUE 用户数据继承、删除来源行和扫描记录（`LibraryScanner.kt:148-157`）。原因：一次提交，失败时整批回滚，不留下半批曲目。
- CUE 接管顺序固定：先写分轨、再 `inheritUserData()` 迁移 `favorite`/`user_order`/`lyric_overrides`，最后删除来源整轨（`LibraryScanner.kt:151-155`）。原因：外键级联先删会带走手动歌词。
- `upsert()` 自己包一层事务；它在扫描外层事务内嵌套调用是当前真实用法，Android `SQLiteDatabase` 同一连接支持嵌套事务，`@Synchronized` 让同一实例的并发调用串行。
- 恢复先写临时库并在 `stage.beginTransaction()` 中校验（`PersonalDataBackup.kt:122-143`），再在 `library.transaction {}` 中合并并 `applyBackupLinks()`（`PersonalDataBackup.kt:283-288`）；取消或异常全部回滚并删除暂存文件。
- 文件、SAF、网络读取必须在写事务外完成；`LyricImporter` 先读内容再开事务，注释明确“内容提供者和 JSON 解码不得持有数据库写锁”（`LyricImporter.kt:77-90`）。
- 异常时不要吞掉后继续写：`CancellationException` 必须重新抛出；只在异步写边界捕获 `SQLiteException`，保留内存最新值等下次检查点重试（`PlaybackStore.kt:53-59`）。

## 本地收藏与快照发布

`LibraryRepository.favorite(song)` 由 `LibraryDatabase.toggleFavorite(id)` 读取当前值并切换。显式的 `setFavorite(id, favorite)` 以 `LibraryDatabase.favorite(id, value)` 的返回值确认行存在，再用 `LibrarySnapshot.withFavorite` 更新快照。两条路径在后台与 `reload()` 共用同一个 Repository 监视器，锁顺序为 Repository → Database。扫描和备份在释放各自的 DB 事务后调用 `reload()`。

未请求加载时只写 SQLite。重复设值复用相同快照，更新收藏无需查全库。DB 抛错或找不到行时跳过发布。进入临界区后检查取消，写入成功后完成发布再由调用方观察取消。歌曲、专辑与收藏筛选从同一个主快照派生。只消费歌曲列表的旧订阅可以使用兼容流。

`FavoriteUpdateTest` 用暂停点交错显式设值、切换和 reload，检查 SQLite、两份只读流、专辑和收藏筛选。把 SQL 写入与快照派生放在同一个同步段，才能避免较早读取的快照覆盖较新结果。

## 播放队列检查点

**范围**。此契约适用于播放服务采用队列、位置更新、账号清理和应用冷启动。

**数据入口**。`PlaybackStore.publish(snapshot, online)` 由采用时间线的服务调用。`LibraryDatabase.savePlayback(snapshot, queueChanged, onlinePayload)` 在同一个 SQLite 事务内更新需要改动的队列行、在线 BLOB 和位置行。`loadCheckpoint()` 得到同一个数据库快照内的数据。

**账号约束**。提交前核对当前账号轮次。MediaSession 只为本应用 UID 的在线媒体条目绑定服务可读标记，账号摘要保留在 AMI 私有存储。退出或成功重新登录先撤销旧标记，再由同一个 Store 串行清除 BLOB。服务主线程只采用媒体条目和发布内存快照，编码与读写用 IO 调度。

**冷读轮次**。`PlaybackService` 在读 SQLite 前捕获 `CloudMusic.queueRecoveryRevision()`，将它随曲序和 BLOB 传入 `recoverQueue(ids, onlinePayload, checkpointRevision)`。成功重新登录会变更该轮次，即使 UID 相同。服务采用时再次检查返回的 `OnlineQueueOrigin`。

| 输入或故障 | 结果 |
| --- | --- |
| 新队列准备完成，控制器拒绝或服务尚未采用 | 上一份完整检查点仍可冷读 |
| 服务已采用，写事务失败 | 继续播放已采用队列，下一个真实检查点重试 |
| SQLite 有新格式行，但负载空、损坏、超限或账号不匹配 | 只恢复可用的本地条目 |
| 读取检查点后成功重新登录或退出 | 丢弃已读取的旧在线负载，保留可用的本地条目 |
| 读取期间登录失败，原账号继续有效 | 允许原检查点按既有授权恢复 |
| SQLite 没有在线行 | 兼容读取旧 `netease-queue.json` 并核对 `account` 或旧 `radioAccount` |
| 新格式成功重读 | 回收旧文件与旧队列偏好，空检查点也进入本分支 |

**用例**。A 已提交后准备 B，在事务前可恢复 A。B 完整提交后可恢复 B。纯进度触发一个位置行写入，在线元数据沿用同一个对象。坏负载和跨账号输入按表中的降级处理。

**断言**。`QueueRecoveryInterruptionTest` 使用新对象验证失败、提交、旧格式与账号边界。`QueueRecoveryAccountTransitionTest` 覆盖已读取旧检查点后的同账号成功重登和失败登录。`PlaybackStoreTest` 对比 SQLite 行数并验证相同位置事件可以重试事务。`QueueRecoveryMediaSessionTest` 使用真实服务重建验证恢复和清空。专用模拟器的 `online-seed` 和 `online-verify` 仪器阶段跨进程核对已提交的替换队列。

**调用纪律**。准备在线曲目只生成候选元数据。服务的实际时间线是唯一的发布入口，同一检查点内的三个部分共用一次事务。

## Query Patterns

- `LibraryDatabase` 的公开读写方法都标 `@Synchronized`（30 处）；生产环境只有一个 `LibraryRepository.db` 实例，跨线程写入靠它串行化。原因：单实例加方法锁，避免多个 writer 竞争。
- 读方法用 `readableDatabase`，写方法用 `writableDatabase`；写方法内的前置读取（如 `inheritedData()`）也用 `writableDatabase`。每次查询都用 `Cursor.use { }`，不泄漏游标。原因：游标不关会泄漏 CursorWindow。
- 生产曲库快照用 `songSummaries()`（`LibraryRepository.kt:112`）；`songs()` 会 JOIN 歌词正文，只用于需要完整快照的测试等场景。单曲歌词按需走 `songLyrics()`/`LyricStore`（`LyricStore.kt:26-49`），不要在主流程加载整库歌词。
- 值一律用 `?` 绑定；批量 `IN` 按实际数量生成占位符并分批（`playbackSongs()` 每批 400，`LibraryDatabase.kt:304-306`；迁移每批 128）。原因：绑定参数避免注入并复用语句，分批避免超长 SQL。
- 长歌词用 `compileStatement(...).simpleQueryForString()` 读取，绕过 CursorWindow 大小限制（`LibraryDatabase.kt:204-209`）；不要把整首歌词塞进列表查询。原因：CursorWindow 有大小上限。
- SQL 字符串只允许拼接代码内固定白名单（表名、列名、固定维度）；用户输入、ID、路径、歌词一律作为参数，不拼进 SQL。原因：拼接值会破坏转义并破坏语句缓存。
- 常用查询依赖索引；歌词关联显式 `INDEXED BY`，避免回表读大文本（`LibraryDatabase.kt:134-135`）。原因：歌词表很大，走错索引会拖慢整库读取。
- `SQLiteException` 只在边界记录固定错误码（如 `LISTENING_WRITE`）并按需重试；不记录原始消息、路径或歌曲内容。原因：诊断不得保留私有内容。

## Data Invariants

1. **ID 命名空间互斥**：本地歌曲 ID 是 64 位十六进制 SHA-256（`LibraryScanner.kt:374`），CUE 分轨是 `sha256(identity#曲号)`（`LibraryScanner.kt:243`），在线歌曲必须以 `netease:` 开头且 URI 以 `ami-cloud://song/` 开头（`core/CloudMusic.kt:225`）；`songs.id` 永远不存 `netease:`。原因：收藏、歌词、队列恢复都按 ID 前缀分流。
2. **`songs` 只由本地路径写**：扫描、本地收藏、曲序、删除、备份链接。云端歌单和红心在对应账号的服务端读写，在线缓存用自身的索引。
3. **重扫保留用户字段**：`upsert` 的 UPDATE 不含 `favorite`、`user_order`、`imported_at`，手动歌词在 `lyric_overrides` 不被覆盖（`LibraryDatabase.kt:383-387`）。原因：扫描只刷新文件元数据，不重置用户数据。
4. **删歌前先迁移 CUE 数据**：`song_lyrics`/`lyric_overrides` 级联删除（`LibraryDatabase.kt:89`、`:95`），CUE 接管必须在同一事务里先继承再删来源行（`LibraryScanner.kt:150-156`、`LibraryDatabase.kt:457-471`）。原因：避免收藏、手排曲序和手动歌词随整轨消失。
5. **在线曲目与本地库分开存储**。云歌队列元数据进 `playback_online_queue`，封面字节进 `cacheDir/OnlineArtwork`。`CloudMusic.recoverQueue()` 按当前账号读取在线元数据，`PlaybackSnapshot.restore()` 按出现次序合并在线项和本地项。
6. **队列表不建外键**：`playback_queue.song_id` 可能指向仅存在于云端的 `netease:` ID，因此不能加 `REFERENCES songs(id)`，也不能假设每个 ID 都能在 `songs` 查到。原因：恢复时本地缺失项应丢弃而不是让事务失败。
7. **统计独立于曲库**：`listening_*` 不挂 `songs` 外键，`music_key` 可为 `netease:<id>` 或 `local:<digest>`（`ListeningStats.kt:83-84`），来源 UUID 区分安装。计时用 `SystemClock.elapsedRealtime()` 累计实际播放时长，`System.currentTimeMillis()` + `ZoneId.systemDefault()` 只决定当时本地日期/小时桶；暂停、换歌、结束时提交小批事务。备份合并同来源同日期同维度取较大值、不同来源求和；`clear()` 删除全部 `listening_*` 后必须插入新的随机来源 UUID。原因：删歌、清缓存、换账号不能让年报丢历史，墙钟或歌曲时长会把统计改成错误口径。
8. **备份只合并不覆盖**：只读写白名单表；合并用 `MAX(millis, excluded.millis)`、`favorite=MAX(favorite,?)`、`user_order=COALESCE(...)`（`BackupMerge.kt:55`、`BackupSongLinks.kt:114`）。原因：重复导入和多设备合并必须单调，旧备份不能降低已记录值。
9. **缓存清理只碰自己的文件**：`LibraryRepository.cleanup()` 只删 `AudioCache`/`Covers` 中未被 `songs` 引用的文件；`OnlineAudioCache.cleanup()` 只清 `cacheDir/online-audio`；`OnlineArtworkCache.cleanup()` 只清 `cacheDir/OnlineArtwork`。原因：跨目录清理会删掉另一来源的媒体。
10. **备份白名单同步**：`PersonalDataBackup.tables` 只含 `listening_*`、`backup_song_links`、`translations`、`netease_lyrics` 和本地歌单与成员关系。`songs`、`song_lyrics`、`lyric_overrides`、`playback_*`、`scan_cache`、`actions` 不直接导出，曲库的用户数据由 `backup_song_links` 间接携带。新增可备份表或列时三处清单（导出、暂存校验、合并）和文档必须一起改。原因：漏改任何一处都会让恢复丢数据或拒绝合法文件。
11. **歌词来源固定**：`netease_lyrics` 只由歌词文件夹导入（`LyricImporter`，数字文件名）和备份恢复（`BackupMerge`）写入；在线播放歌词只进 `data/CloudMusic` 内存缓存。`lyric_overrides` 只由手动关联（`setLyrics`）、CUE 继承和备份链接写入。原因：重扫或在线播放不得覆盖用户手动关联。
12. **歌单成员引用本地备份关联**：解析先用原曲目 ID，再使用已确认的备份匹配。扫描和 CUE 更新不会删除成员，缺失成员保留位置和展示信息。删除歌单时只移除成员及选中关联，保留 UUID 删除记录以防同一备份重复导入后复活。SQLite 将本地修改和写入回执原子提交，建单 ID 由调用方及请求编号派生。

## Known Debt

- R5：排序、删除和手动歌词关联与扫描仍可能交错。扫描与备份持有 `importLock`，收藏写入与重载发布共用 Repository 监视器。

## Forbidden Patterns

- 维持两端的手写 SQLite。备份、数据库迁移和事务回归直接覆盖现有 SQL。架构边界见 [AGENTS.md](../../../AGENTS.md)。
- 新增密钥、Cookie、Agent 令牌等凭据必须经 `SecretStore` 保存；不得写入 SharedPreferences、SQLite、备份、Agent 结果或日志。原因：只有 Keystore 密文能排除备份，且密钥不出设备。
- 不为曲库、歌词、统计、队列另建持久数据库；只有 `OnlineAudioCache` 的可重建缓存和恢复暂存库是例外。原因：多库会让备份和清理各说各话。
- 不用复制 `ami.sqlite3` 或凭据文件的方式做换机、备份或修复；使用 `PersonalDataBackup`（`LOCAL_DEVELOPMENT.md:96`）。原因：整库复制会带出凭据和私有路径。
- 不在主线程读写数据库；仓库协程作用域固定 `Dispatchers.IO`，界面读取也要 `withContext(Dispatchers.IO)`（`LibraryRepository.kt:47`、`SettingsScreen.kt:96`）。原因：主线程 IO 会卡帧并触发 StrictMode。
- 不把用户输入、歌曲 ID、路径拼进 SQL；不在 `IN (...)` 里直接拼字符串列表而不绑定参数。原因：拼接会破坏转义。
- 不在迁移中删表、重建用户表、清空字段；不用“检测到异常就删库”解决版本冲突。原因：用户无法恢复被删的曲库和歌词。
- 不把 `favorite`、`user_order`、`imported_at` 加进 `upsert` 的 UPDATE。原因：重扫会重置用户数据。
- 不在事务中做 suspend 调用、网络、SAF 或文件下载；先完成 IO 再开事务。原因：长事务会阻塞其他写入并扩大回滚成本。
- 不新增无上限缓存：现有 `actions` 保留 200 条、`online-audio` 有 512 MiB 默认预算、7 天回收和 2000 条未缓存历史行上限（`OnlineAudioCache.kt:107`）、统计 pending 上限 256；`translations` 只由显式翻译和备份导入写入，不要扩成自动预取。原因：无界增长最终会挤占用户存储。
- 不跨目录清理：本地 NCM/封面、在线音频、在线封面各自目录分离。原因：一个清理器不能判断另一个来源的文件是否仍被引用。

## Code Examples

### Upsert 保留用户字段（`app/src/main/java/com/longzhousz/ami/data/LibraryDatabase.kt:383`）

```kotlin
// UPDATE preserves user order, favorites and the original import time on rescans.
if (writableDatabase.update("songs", v, "id=?", arrayOf(song.id)) == 0) {
    v.put("imported_at", song.importedAt)
    writableDatabase.insertOrThrow("songs", null, v)
}
if (song.lyrics.isNotEmpty() || song.lyricTranslation.isNotEmpty()) {
    writableDatabase.replaceOrThrow(
        "song_lyrics",
        null,
        ContentValues().apply {
            put("song_id", song.id)
            put("original", song.lyrics)
            put("translated", song.lyricTranslation)
        },
    )
} else {
    writableDatabase.delete("song_lyrics", "song_id=?", arrayOf(song.id))
}
```

### 扫描批事务（`app/src/main/java/com/longzhousz/ami/data/LibraryScanner.kt:148`）

```kotlin
fun flush() {
    if (pending.isEmpty()) return
    repository.db.transaction {
        pending.forEach { write ->
            write.songs.forEach(repository.db::upsert)
            write.inherited.forEach { repository.db.inheritUserData(it.data, it.ids) }
            write.removed.forEach(repository.db::remove)
            if (write.record != null) repository.db.saveScanRecord(write.record) else repository.db.removeScanRecord(write.key)
        }
    }
    pending.clear()
    pendingCount = 0
    pendingLyrics = 0
    if (System.nanoTime() - lastReload >= 750_000_000L) {
        repository.reload()
        lastReload = System.nanoTime()
    }
}
```

### 迁移分支（`app/src/main/java/com/longzhousz/ami/data/LibraryDatabase.kt:62`）

```kotlin
override fun onUpgrade(
    db: SQLiteDatabase,
    oldVersion: Int,
    newVersion: Int,
) {
    if (oldVersion < 2) {
        db.execSQL("ALTER TABLE songs ADD COLUMN netease_id TEXT")
        db.execSQL("ALTER TABLE songs ADD COLUMN lyric_translated TEXT NOT NULL DEFAULT ''")
        createLyricsTables(db)
    }
    if (oldVersion < 3) createPerformanceTables(db)
    if (oldVersion < 4) createLazyLyricsTables(db)
    if (oldVersion < 5) createListeningTables(db)
    if (oldVersion == 5) migrateListeningOrigins(db)
    if (oldVersion < 6) createBackupLinks(db)
    if (oldVersion < 7) createLocalPlaylistTables(db)
    if (oldVersion < 8) createPlaybackOnlineQueueTable(db)
}
```

## References

- [本地导入与在线账号：数据边界与代码地图](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md) — 第 8 节不变量、第 12 节检查清单
- [个人数据备份与恢复](../../../docs/DATA_BACKUP.md) — schema 8、白名单与合并规则
- [状态、检查与诊断](../../../docs/ENGINEERING.md) — 私密诊断与静态检查
- [本地构建与真机调试](../../../docs/LOCAL_DEVELOPMENT.md) — 工具链、测试边界、备份迁移
- [产品约束与行为文档](../../../docs/PRODUCT_CONSTRAINTS.md)
- [AMI 界面设计规范](../../../docs/UI_DESIGN.md)
- [播放流程](../../../docs/PLAYBACK_FLOW.md) — 队列恢复、统计写入
- [Agent Bridge 接口](../../../docs/AGENT_BRIDGE.md) — 本地／云端红心分流
