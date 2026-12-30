# Quality Guidelines

> 适用范围：Android、Windows 与共享代码的实现和检查。本文件需在任务的 `implement.jsonl` / `check.jsonl` 中显式登记后才会注入子代理；未登记时由 `trellis-before-dev` / `trellis-check` 按需读取。
> 摘要：本文件把 [协作约定](../../../AGENTS.md)、[开发约束](../../../docs/ENGINEERING.md) 与 [本地导入/在线数据边界](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md) 里分散的质量规则收拢为可执行条目；只记录仓库现有做法，不描述理想架构。
> 必读：改界面前读 [界面设计规范](../../../docs/UI_DESIGN.md)；构建、测试与真机边界读 [本地开发](../../../docs/LOCAL_DEVELOPMENT.md)；长期取舍读 [产品约束](../../../docs/PRODUCT_CONSTRAINTS.md)。
> 分层细节：数据库 schema／迁移／事务读 [数据库规范](./database-guidelines.md)，错误码与取消传播读 [错误处理](./error-handling.md)，日志与诊断边界读 [日志规范](./logging-guidelines.md)；本文件不重复它们的全文。

## Working Order

- 开始前先看分支、远端基线和未提交改动，保留用户已有工作；直接完成已授权、常规且可逆的实现，不重复索要确认（[AGENTS.md](../../../AGENTS.md)）。
- 先读 [文档索引](../../../docs/README.md)、[当前交接](../../../docs/LOCAL_HANDOFF.md)、[本地开发](../../../docs/LOCAL_DEVELOPMENT.md) 与 [产品约束](../../../docs/PRODUCT_CONSTRAINTS.md)；归档只用于历史追溯。
- 改动落到对应包前先读相关专题；改 `data/` 先读 [数据库规范](./database-guidelines.md)，改错误与日志边界先读 [错误处理](./error-handling.md) 和 [日志规范](./logging-guidelines.md)；任务结束把新的可验证约定写回 `.trellis/spec/`，不要把结论只留在对话里。

## Architecture And Dependencies

- 单仓库维护 Android `:app`、Kotlin Multiplatform `:shared` 和 Compose Desktop `:desktop`。见 [Windows 与共享模块](../../../docs/WINDOWS.md)。业务契约只依赖共享层，客户端分别组装平台适配。
- 依赖手工装配而非容器：`AmiApplication.kt:27` 用 `lazy` 持有 `LibraryRepository`；`AmiViewModel.kt:16-20` 通过构造参数注入 `TranslationClient` 工厂与 `TranslationModelCatalog` 工厂，公开构造器只绑定真实实现。
- 按职责落位：`core/` 放模型、协议与纯计算（如 `core/NeteaseWeb.kt:20` 的 Cookie 规范化），`data/` 放磁盘、数据库与 HTTP（`data/NeteaseTransport.kt:21`），`playback/` 放 Media3 服务，`ui/` 只放 Compose；新代码放进已有层，不新建“通用”层。
- 依赖方向保持现有边界：`data/` 不 import `ui/`；`ui/` 不得新增直接持有 `LibraryDatabase`、调用 `WorkManager` 或直接写 `SharedPreferences` 的代码（既有 `SettingsScreen` 经 `model.repository` 只读 `repo.db`、调用 `repo.scan()`/`repo.forgetRoot()` 是已记录例外，见[目录结构](./directory-structure.md)的 Dependency Direction）；`core/` 不出现 `Context`／`Uri`／`android.*`。`core/LibrarySnapshot.kt` 的 `androidx.compose.runtime.Immutable` 是现存模型注解，不是新增 Android 依赖的理由。
- SQLite 保持手写。`LibraryDatabase` 使用 `SQLiteOpenHelper`（当前 schema 8），在 `onCreate` 与升级路径中维护表结构。迁移按 [数据库规范](./database-guidelines.md) 执行。
- 全应用只有一个 `LibraryRepository.db` 实例；新增功能复用它，不另开 `LibraryDatabase` 连接或第二个 writer，否则会绕过 `@Synchronized` 与事务（[数据库规范](./database-guidelines.md) Storage Map）。
- 新增依赖前先看 `app/build.gradle.kts:81` 的现有清单，能用标准库或已装依赖完成就不要新增依赖。

## State And UI

- 组合函数只调用意图方法，不自己拼装状态：`ui/AmiApp.kt:247` 的 `onPlay = { list, index -> model.play(list, index) }`、`:430` 的 `model.act("player.toggle")` 是标准入口。
- 对外只暴露只读流：`AmiViewModel.kt:25-26` 的 `_message` 私有、`val message = _message.asStateFlow()` 公开；`PlaybackStateHolder.kt:47`、`OnlineStateHolder.kt:41`、`LibraryStateHolder.kt:41` 等持有者的状态流同样只通过 `asStateFlow()` 公开。
- 持久化与内存状态由同一持有者更新：`AmiViewModel.kt:55-61` 的 `setTheme` 同时写 `prefs` 与 `_theme.value`；`PlaybackStateHolder.kt:262-267` 的 `setTranslationStyle` 同理，避免重启前后不一致。
- 旧结果不能清掉新状态：`AmiViewModel.kt:52` 用 `_message.compareAndSet(value, null)` 只消费同一条消息，旧 Snackbar 结束时不会吞掉更新的错误。
- 组合函数禁止直接写偏好或可变流：`ui/` 下没有 `prefs.edit()`；新增设置写入经 `AmiViewModel` 或对应 holder 的意图方法。既有 `SettingsScreen` 调用 `repo.setAudioCacheLimit()`/`repo.scan()`/`repo.forgetRoot()` 与 `ui/AmiApp.kt:283` 读取统计尺度是已记录例外，不要扩大。
- 改界面前先读[界面设计规范](../../../docs/UI_DESIGN.md)。普通列表和结构面板使用主题表面。小内容卡使用 `GlassCard`，独立控件、分组和弹窗沿用 `LiquidGlass.kt` 中的共享材质。需要折射标签或轨道的透镜采样独立的兄弟图层，文字及操作各保留一份无障碍节点。
- 触控目标至少 48 dp、纯图标有可读无障碍名称、选中态有语义：规范见 [UI_DESIGN.md](../../../docs/UI_DESIGN.md) 的手势与动效一节。
- 滚动顶栏在当前可交互的列表或网格中观察手势实际消耗的垂直位移，始终返回零消费。手势收展只改变工具栏的绘制和可见性，列表继续使用展开时的顶部留白。搜索和顶栏菜单可固定显示，玻璃采样的内容层位于控件之外。见 [UI_DESIGN.md](../../../docs/UI_DESIGN.md) 的手势与动效一节。
- 新用户可见文案写进 `res/values/strings.xml`；迁移期间允许旧硬编码继续存在，但新代码不要增加硬编码（[目录结构](./directory-structure.md) 的 Placement Rules；`docs/ENGINEERING.md:38`）。
- 翻译保持按需生成与手动选择：模型预设刷新或 `translationModels.autoUpdate` 不得覆盖 `translationModels.selection`，不得因此自动生成新的 AI 译文或重新计费；翻译按钮默认先取网易云自带译文，不主动生成 AI 译文；不新增翻译任务列表、生成进度、生成时间或模型记录（[产品约束](../../../docs/PRODUCT_CONSTRAINTS.md)）。

## Async And Resources

- 磁盘、数据库、SAF 与网络调用放后台：`LibraryStateHolder.kt:49`（导出）、`:80`（恢复）、`:121`（本地写入）用 `withContext(Dispatchers.IO)`，`PlaybackService.kt:387` 在 IO 上恢复队列；主线程只做状态提交。
- 取消协程要继续抛出：`LibraryStateHolder.kt:104`、`PlaybackStateHolder.kt:134`、`OnlineStateHolder.kt:91` 都先 `catch (cancelled: CancellationException) { throw cancelled }`，只有真实失败才记诊断并提示。
- 长任务循环主动检查取消：`LibraryStateHolder.kt:63` 在复制循环里 `coroutine.ensureActive()`，`PlaybackStateHolder.kt:175` 在歌词任务中 `ensureActive()`；否则停止按钮和换歌只能等任务自然结束。
- 异步结果按歌曲、访问轮次或账号隔离：`PlaybackStateHolder.kt:176-180` 以歌词 revision、`translationEpoch` 和 `currentKey()` 拦截迟到译文；`OnlineStateHolder.kt:273` 用 `likesSession` 只避免同一会话重复刷新，旧会话结果由 `NeteaseLikes.kt:51,62,69-87` 的 session 校验和 `OnlineStateHolder.kt:283/290` 的 `cloud.likes.value.session == session` 拦截。
- 根组合只订阅当前歌曲投影，不订阅完整在线 catalog：`PlaybackStateHolder.kt:69` 的 `currentSong` 由播放 ID 与两侧快照组合，`:90` 的 `findSong` 按需查曲库；整库复制会让大曲库的每次更新都重组根界面。在线页本身仍会订阅在线曲库，这是页面级读取。
- 不整库预取封面、音频或歌词：播放页只为下一首准备约两秒音频、显示尺寸封面和下一首歌词（[播放流程](../../../docs/PLAYBACK_FLOW.md)），遵循 [产品约束](../../../docs/PRODUCT_CONSTRAINTS.md) 的按需边界。
- 缓存必须有界：`data/AppDiagnostics.kt:8-9` 的诊断通过 `core/ErrorJournal.kt:35` 的 50 条环形记录；图片内存缓存上限为 12%（`AmiApplication.kt:43`）；在线音频与封面分别有 `cleanup()`（`OnlineAudioCache.kt:162`、`OnlineArtworkCache.kt:197`），不要新增长期无界缓存。
- 不新增长期轮询或帧任务：Agent 交换仅在应用前台每 3 秒检查一次（`ui/AmiApp.kt:141-146`、[Agent Bridge](../../../docs/AGENT_BRIDGE.md)），单次最多处理 20 个请求、每个请求不超过 32 KiB（`data/AgentBridge.kt:178-179`）；自动缓存避开前台与播放缓冲（[播放流程](../../../docs/PLAYBACK_FLOW.md)）；能用事件、现有十秒检查点或可见性停启解决就不要加计时器。
- Agent 确认请求只在专用界面由用户决策，执行仍走同一持有者路径；请求级取消只影响尚未写结果的在途请求，不要把取消扩展到已经写结果或已提交持久化的操作（[开发约束](../../../docs/ENGINEERING.md)）。
- 播放持久化保持单写入者：`PlaybackStore.kt:18` 明确“一个进程一个 writer”，位置检查点不重写队列（`:39` 只在队列变化时写队列）；新增持久化不要开第二个 writer。
- 备份导出／恢复共用 `repository.importLock`（`LibraryStateHolder.kt:103`）；扫描由 `ImportWorker` 持同一把锁（`data/ImportWorker.kt:45`）。手动收藏、排序、删除和歌词关联当前不持 `importLock`，这是已知边界（[本地导入与在线账号](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md) R5）；改动这些路径时不要假设它们已串行化，也不要另开第二个曲库 writer。导出／恢复流式写临时文件，不把整库或整个备份载入内存。
- 备份是 `ami.personal` / version 2 的固定表白名单与设置白名单，最大 64 MiB；曲目／关联／译文各最多 50,000 条，日／小时计数各最多 400,000 条，单文本字段最多 2,000,000 字符。新增可备份个人数据必须同时改 `PersonalDataBackup.tables` / `BackupSettings.keys` 与校验；不要加入 Cookie、API Key、Agent 令牌或调用权限、云端红心、在线歌单、音乐/封面文件、音源 URL、SAF 授权、原始路径、安装权限或播放队列。系统自动备份与设备迁移保持禁用（`allowBackup=false` 与 `data_extraction_rules` 全域 exclude），个人数据交换只走 `ami.personal` 的手动导出恢复，保留 version 1 的读取兼容（[备份恢复](../../../docs/DATA_BACKUP.md)）。
- 通过已登录账号读在线歌单、专辑、曲库及红心。远程写入限于红心和经授权的自建歌单操作。当前队列、封面、播放检查点及建单收据按各自规则保存在应用目录。[本地导入与在线账号](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md)

## Diagnostics And Privacy

- `AppDiagnostics.errors` 仅驻内存（`data/AppDiagnostics.kt:8-9`），Debug 才启用 StrictMode 的主线程磁盘／网络与资源泄漏检查（`AmiApplication.kt:21-23`）；正式与优化包不启用。
- `ErrorJournal` 只保留错误码、异常类型和 UTC 时间，容量 50（`core/ErrorJournal.kt:35`）；不保存异常对象、堆栈、消息、路径、URL、账号标识或 Cookie。
- 复制诊断只在用户主动操作时附带最近五条；不要新增后台上传、文件日志或诊断面板。

## Formatting And Static Checks

- 格式工具固定为 Spotless 8.11.0 / ktlint 1.8.0（`build.gradle.kts:4`、`:21`），detekt 1.23.8（`build.gradle.kts:30`）；版本随 Gradle 文件走，不按编辑器默认值改格式。
- `.editorconfig:4-8` 固定 UTF-8、LF、4 空格、保留文件末尾换行；`*.kt` 使用 `ktlint_official`，`max_line_length = 160`（`.editorconfig:12-13`）。
- 通配导入保留（`.editorconfig:16` 关闭 `no-wildcard-imports`），因为现有 Compose、协程与断言 DSL 依赖这种写法；`max-line-length` 规则关闭（`:18`），避免 SQL、协议常量和夹具文本被硬截断。
- detekt 关闭默认全量规则（`build.gradle.kts:31`），只启用圈复杂度 18、长函数 80（忽略 `@Composable`）和宽泛异常捕获（`config/detekt.yml:8-27`）；`maxIssues: 0`、`warningsAsErrors: true`（`config/detekt.yml:2`、`:6`）。
- 新代码先按规则拆小；只有解析、SAF、数据库失败必须统一收口时才局部抑制并写理由，例如 `LibraryStateHolder.kt:98` 的 `@Suppress("TooGenericExceptionCaught") // SAF, JSON and SQLite failures share one user-visible boundary.`。
- `config/detekt-baseline.xml` 当前保留格式提交后已存在的 81 条历史告警（33 条圈复杂度、9 条长函数、39 条宽泛异常捕获，分布在 40 个文件，包含拆分前 ViewModel 等）；不要重建基线来掩盖新增告警，也不要把新文件塞进基线。

## Check Commands And Commit Order

- 提交前运行仓库 Wrapper：`./gradlew spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug`（[LOCAL_DEVELOPMENT.md](../../../docs/LOCAL_DEVELOPMENT.md)）。
- 只修格式时先跑 `./gradlew spotlessApply`，再单独跑 `spotlessCheck`；自动修正可能触碰多文件，不能混进行为提交。
- PR 验证 Debug、静态检查、单元测试、桥接与两版 Android 核心清单。合并到 main 后，两端仅在确认实际测试的 Git 树相同、对应 PR 最新运行的所需任务均通过时复用检查，否则重跑。主分支从源码重新打包。周检有新提交时跑全量。正式发布前对同一提交执行完整 `Android` 工作流，确认两项设备覆盖检查、优化构建、启动检查和原签名验签均通过。Android 发布标签可复用同一提交在 main 上最近一次手动全量检查的成功结果，证据不足仍跑全量。详见[本地开发](../../../docs/LOCAL_DEVELOPMENT.md#github-actions-测试范围)。
- 格式化与行为修改分开提交：`docs/ENGINEERING.md:17` 记录了先独立完成格式提交 `4ea431e`、再做行为修改的顺序。
- 实现流程按 Trellis 工作流执行：先读本 spec 与相关 `docs/`，实现后跑检查，再把新知识写回 `.trellis/spec/`，最后按变更单元提交（`.trellis/workflow.md` 的 Phase 2／3.3／3.4）；未运行的检查要在结论里写明，不能写成通过。

## Testing And Evidence Boundaries

- 架构回放在对照与候选使用同一套合成输入和采样器，先测同版本组间波动。就绪回执、输入恢复、Media3 采用、位置实际推进使用各自的证据字段，冷进程启动和模型联网独立取样。复用 [架构对照回放](../../../qa/assistant-harness/README.md) 的命令、字段和阈值。
- JVM 单测覆盖协议、解析与状态机：`app/src/test/java/com/longzhousz/ami/data/AgentProtocolTest.kt`、`app/src/test/java/com/longzhousz/ami/core/NeteaseWebTest.kt`、`app/src/test/java/com/longzhousz/ami/core/MusicCoreTest.kt`、`app/src/test/java/com/longzhousz/ami/data/NeteaseLikesTest.kt` 是无设备回归的主要证据。
- `AgentProtocol` 规则变化至少运行 `./gradlew testDebugUnitTest --tests '*AgentProtocolTest' --no-daemon`（[LOCAL_DEVELOPMENT.md](../../../docs/LOCAL_DEVELOPMENT.md)）。
- 仪器测试只在专用模拟器或独立测试安装运行：测试 runner 是 `RecoverySeedInstrumentation`（`app/build.gradle.kts:15`），`connectedDebugAndroidTest` 会写入夹具、清理并重建测试曲库；不要放到用户日常安装上。
- 多设备 ADB 必须用 `-s YOUR_SERIAL` / `-s emulator-5554` 指定已授权目标；不指定序列号可能把测试数据装到错误设备。
- 整页留图用 `ComposeTestRule.saveDisplayedScreen`。单窗口先等帧提交和下一次显示回调，再取系统截图。独立弹窗等多窗口场景用 `overlay = true` 直接获取合成画面。API 33 上强制重绘和 PixelCopy 等待缓冲区都可能超时。帧提交、截屏、编码和写入失败必须报告。颜色、对比度与几何断言保留原有的节点或根视图像素读取。
- 在播放队列的调色板测试中，读取弹窗自身的节点区域。保留原采样位置、亮度和色差断言。系统返回 `PixelCopy.ERROR_TIMEOUT` 时只能在原 15 秒内重新取样，同一时刻最多一个未完成的读取。其他错误、未收到回调或一直未达到颜色要求都要失败。
- 模拟器只证明布局与流程：AGSL 液态玻璃渲染、帧率、耗电、听感和 vivo 原子岛必须用真机证据（[LOCAL_DEVELOPMENT.md](../../../docs/LOCAL_DEVELOPMENT.md)、[产品约束](../../../docs/PRODUCT_CONSTRAINTS.md)）。
- 改界面按[界面设计规范](../../../docs/UI_DESIGN.md)验收：在模拟器沿真实入口走普通点击、长按、选择、点外关闭、系统返回和快速重开；本地与网易云共用的组件分别走通；浅色、深色、大字号各检查一次；在纯色和高反差封面/文字上检查玻璃与选中态；记录设备、夹具与覆盖路径。真机流畅度与系统集成只用真机证据。
- 设备操作边界：只在已授权目标上操作；不 root、不 `pm clear`、不卸载/清数据换取可调试状态；Preview 不用 `run-as`；登录、令牌与 API Key 只在手机界面由用户输入，不通过 ADB 输入或导出；诊断脚本只采集，不点击、不安装、不清数据、不改设置；需要 AOSP userdebug/root 的 CI 主机夹具不得在零售 X300 上运行（[本地开发](../../../docs/LOCAL_DEVELOPMENT.md)）。
- 未运行、断连、跳过和失败都不算通过；测试、安装包身份和真机结论必须写清实际验证范围。
- 改 `LibraryDatabase` schema 或迁移时，除 `testDebugUnitTest` 外要补旧版本夹具升级测试；现有 `NeteaseImportTest.upgradingExistingVersionOneDatabase...`、`ListeningStatsStoreTest.realVersionFourUpgrade...`、`PlaybackStoreTest.versionTwoUpgrade...` 分别覆盖 v1／v4／v2。不要改写已发布迁移分支（[数据库规范](./database-guidelines.md) Migrations）。

## Delivery And Release Workflow

- `main` 保留源码与当前文档，APK 只放 GitHub Releases，历史与标签保留；更新日志写 Releases，README 只作中英产品介绍和稳定入口，不写逐版日志、版本号或安装包文件名（[AGENTS.md](../../../AGENTS.md)）。
- 发布按当前签名构建：`app/build.gradle.kts:21-30` 只在设置 `AMI_KEYSTORE_PATH` 时创建 `distribution` 签名配置，其余三个变量由环境读取；四个变量由安全环境提供，密钥、密码与本机路径不进入仓库（[本地开发](../../../docs/LOCAL_DEVELOPMENT.md)）。
- [双端 Release](../../../docs/LOCAL_DEVELOPMENT.md#准备双端-release-草稿) 的附件只保留同一 main 提交的 APK 和 MSI，SHA-256 值写入更新说明。便携 ZIP 与 TXT 校验清单保留在 Actions。
- 交付 GitHub 构建的签名 APK、MSI 和便携 ZIP 前，确认该次打包的 `provenance` 任务成功。复用 PR 测试结果时仍需对新文件生成并验证证明，详见[核验双端安装包来源](../../../docs/LOCAL_DEVELOPMENT.md#核验双端安装包来源)。
- 覆盖安装前核对包名与证书；`INSTALL_FAILED_UPDATE_INCOMPATIBLE` 只能靠正确签名解决，不要卸载应用或清数据，否则会丢失曲库、收藏、译文和 SAF 授权（[LOCAL_DEVELOPMENT.md](../../../docs/LOCAL_DEVELOPMENT.md)）。
- `REQUEST_INSTALL_PACKAGES` 只存在于 `app/src/musicPreview/AndroidManifest.xml:3`；改安装流程时检查各变体合并后的清单，不要把它扩散到其他构建类型。
- 应用内更新只允许固定公开仓库 Releases 的更高版本 `AMI-Android-<version>.apk`：排除草稿、预发布和其他构建；下载后校验官方 SHA-256、本应用包名、与已安装应用相同的签名证书、更高 versionCode/versionName、minSdk，且只允许 GitHub 官方 HTTPS 对象地址的重定向，请求不携带 GitHub 登录令牌。只有用户进入设置且无其他覆盖窗口时才提示；不新增周期检查、下载进度页、通知或自动安装，安装必须走系统确认（[更新规则](../../../docs/APP_UPDATES.md)）。
- 本机日志、截图与分析产物放已忽略的 `artifacts/`（`.gitignore:9`），不提交账号内容或设备私有资料；文档中的版本、包名、证书与验证结论必须和实际运行一致。
- 行为变化同步更新对应专题文档；只在应用代码变动时生成新版本，纯文档整理不重新打包（[文档索引](../../../docs/README.md)）。

## Review Checklist

- [ ] 本地 ID 仍是 64 位十六进制、CUE 仍是 `sha256(identity#曲号)`（`core/Models.kt:76-89`、`LibraryScanner.kt:243`）；在线 ID 以 `netease:` 开头且 `uri` 以 `ami-cloud://song/` 开头（`core/CloudMusic.kt:165-168`、`:225`）。
- [ ] `songs` / `lyric_overrides` 仍只由本地路径写；`LibraryScanner` 不调用 `CloudMusic` / `NeteaseAccount`；除用户授权的 SAF 读取外，它唯一的外部请求是无凭据的网易云封面 CDN（[本地导入与在线账号](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md)）。
- [ ] 本地收藏与云端红心按 `isCloudSong()` 分流。云端自建歌单的编辑和删除经过当前账号及所有权校验。
- [ ] `upsert` 的 UPDATE 没有加入 `favorite`、`user_order`、`imported_at`（`LibraryDatabase.kt:383-385`），CUE 接管仍迁移用户字段（`LibraryDatabase.kt:456-467`）。
- [ ] 在线缓存、本地 NCM／封面缓存、在线封面目录仍分离；备份白名单没有 Cookie、API Key、云端红心、在线歌单、SAF 授权、原始路径或播放队列。
- [ ] 队列恢复仍按原 ID 顺序映射，账号不一致时不载入在线项；退出登录仍清理在线队列与 FM 续接状态。
- [ ] 改播放恢复链路时，恢复后的 `listeningTrack().key`/`albumKey` 与正常播放一致（`playbackSongs()` 需带回 `netease_id`、`album_artist`；当前 R4 债务见[数据库规范](./database-guidelines.md#known-debt)）。
- [ ] 红心写入仍校验 session／pending，失败回滚不写新账号；Agent 的 `agentOnline` / `agentLibrary` 检查仍在 `AgentBridge.hasPermissions()` 追加（`data/AgentBridge.kt:301-313`）。
- [ ] 新状态由意图方法修改、对外只读；组合函数没有直接写偏好或可变流。
- [ ] IO 不在主线程，取消继续抛出，迟到结果按歌曲／轮次／账号隔离。
- [ ] 没有新增整库复制、整库预取、无界缓存或长期轮询。
- [ ] 格式与行为改动分开；`spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug` 的实际结果已记录。
- [ ] 新增行为有对应测试；没跑过、跳过或失败的项目没有写成通过。
- [ ] 新增可备份个人数据已同时加入 `PersonalDataBackup.tables` / `BackupSettings.keys` 和校验，且没有把凭据、Agent 令牌或权限、在线数据、音乐文件、SAF 授权、原始路径或播放队列加进备份；系统自动备份仍禁用。
- [ ] 数据库 schema／迁移改动有对应旧版本夹具升级测试，没有改写已发布迁移分支。
- [ ] 新用户可见文案进入 `res/values/strings.xml`，没有新增硬编码。

## Forbidden Patterns

- 提交或记录凭据、签名文件、Cookie、私人媒体、原始异常消息、URL、路径或密钥；诊断只允许固定错误码、异常类型和 UTC 时间（`data/AppDiagnostics.kt:8-9`、`core/ErrorJournal.kt:35`）。
- 用卸载、清数据或重写 Git 历史处理兼容问题；这些操作会破坏用户数据或团队历史。
- 刷新 detekt 基线、删除格式规则或无理由全局抑制来让检查变绿。
- 在组合函数里写偏好或可变流、从 UI 直接改持久化状态。
- 在主线程做磁盘／网络 IO，吞掉 `CancellationException`，或让旧请求覆盖新歌曲／新账号结果。
- 整库复制、整库预取封面／音频／歌词、无界缓存或新增长期轮询。
- 在没有任务收益说明时引入 DI 框架、ORM、新网络库或通用架构层。
- 另开 `LibraryDatabase` 实例、绕过 `@Synchronized`／事务，或为曲库引入第二个 writer。
- 让 `LibraryScanner` 调用 `CloudMusic` / `NeteaseAccount`，或让在线路径写 `songs` / `lyric_overrides`。
