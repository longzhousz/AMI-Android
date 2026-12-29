# Windows 播放与本地接力

## 适用范围

修改 Windows 页面、曲库增量扫描、媒体会话、跨端接力或相关助手命令时使用。两个客户端拥有各自的曲库和播放会话，界面见 [Windows 使用说明](../../../docs/WINDOWS.md)。

## 入口

- 桌面库由 `Library.prepareScan(root: File?)`、`ScanRequest.read()`、`Library.commitScans(plans: List<ScanChanges>)` 完成扫描。表结构与迁移见[数据库规范](./database-guidelines.md#windows-曲库)。
- Windows 的 `MediaPublisher.accept(frame: MediaFrame?): MediaAvailability` 接收播放快照，`MediaEvents.invoke(command, position, token)` 回传输入。原生适配器位于 `desktop/src/windows`，常规客户端逻辑仍在 Kotlin。
- 共用入口为 `Handoff.code(song: Song, positionMs: Long): String?` 和 `suspend Handoff.match(input: String, local: List<Song>, state: PlaybackState): HandoffMatch`。界面使用 `HandoffReader.edit`、`preview`、`confirm`。双方播放器分别实现 `acceptHandoff`。

## 窗口与页面

- [Windows 界面](../../../docs/UI_DESIGN.md)沿用黑白配色和玻璃材质，按横向窗口组织布局。窗口内始终只激活一个 `Page`，`Destination` 决定左侧导航选中项。键盘、助手和点击均经 `DesktopModel`，切换来源和进入子页不改播放队列。
- `SlidingTabs` 的左侧导航用纵向拖动与上下键，顶部分段及接力弹窗用横向拖动与左右键。用 `LocalTopSpace`、`LocalBottomSpace` 预留悬浮控件实测空间。长文和分组使用 `panelSurface`，需要从滚动内容采样的浮动组件使用 `floatingGlass`。
- Windows 托盘菜单由 Win32 的 Unicode 字符串项绘制，避免 AWT 菜单的单字体缺字。菜单与其隐藏窗口在同一工作线程创建和释放，操作回到桌面 UI 线程执行。运行时自检从原生菜单按命令号读回中文标签。
- 来源切换依据已入库歌曲判断。空目录、扫描失败和仅有播放队列都不显示切换。空库恢复网易云会话时不主动弹登录窗，保留「更多」和设置里的导入入口。
- 后台筛选结果必须带上生成这批行的关键词。原列表与搜索结果分别保存位置，按结果对应的关键词选择位置，避免很短的旧结果覆盖原列表锚点。云端查询在请求开始时就登记归属，离开或清空时取消旧请求。
- `Library.listening` 在数据库线程读取同一时段的按曲与分时统计，周、月、年采用共享的 `ListeningPeriod` 和左闭右开日期范围。累计记录独立保留。
- `WindowsTitleBar` 跟随主窗口的 `LocalTones` 设置原生标题栏，高对比度时恢复系统色。通知区用 `TrayPopup` 为静态项和动态新增项指定同一套支持中文的字体。
- `FavoriteWall` 仅从已加载的前 512 首选取最多 80 张专辑，按可用宽度铺满 96 dp 方格。高缩放使用 256 px 缩略图，云端图片不进入本地缩略图缓存。

### 导航和设置入口

- `DesktopModel.openTab(destination: Destination)` 解析上次浏览的来源。单击侧栏用 `tab`，双击用 `refreshTab`。助手「打开曲库」「打开我喜欢」走 `openTab`，明确选择歌曲列表时走 `navigate(Page.Library)`。
- `openSetting(value: Setting?)` 与 `openReport(value: ListeningPeriod?)` 分别进入设置和报表。设置的空值表示返回分组页，报表的空值表示累计。`appearance(style: Appearance)`、`assistantShortcut(show: Boolean)` 只更新桌面偏好。旧偏好缺字段时跟随系统且关闭快捷入口。

## 数据契约

- 文件、CUE 和附属文件共同决定扫描标记。以真实目录为准，保留首次导入时间和独立的个人记录。读取媒体文件与提交数据库分离，防止长时间占用播放检查点和红心写入线程。
- 同时读取播放状态与队列曲目时，异步订阅 `DesktopPlayer.playback`，同步读取一次 `DesktopPlayer.snapshot`。由播放线程的 `publish` 一并更新。只需要进度或播放模式时可以直接订阅 `PlaybackPort.state`。不要跨两次读取拼装歌曲与序号，否则移动其他条目可能触发错误的空曲目，进而重载歌词或注销暂停中的系统媒体会话。
- 媒体会话只发布显示字段、时长、相对时间和播放状态。空队列、用户关闭和进程退出都要注销。回调须匹配存活会话的令牌，再由播放线程核对当前条目和队列修订。
- `AMI1` 使用不区分大小写的 Base32 文本。载荷为 60 位曲目摘要、20 位四舍五入到秒的时长、25 位进度和 15 位输入校验。进度以 100 ms 为单位向下取整，CUE 用分轨内时间。文本先做 NFKC、去首尾空白、小写和合并连续空白。曲目摘要取 UTF-8 编码的「规范化标题的 UTF-16 长度 + 冒号 + 标题 + 艺人」的 SHA-256 前 60 位。校验取前缀与不含分隔符的载荷文本的同一摘要低 15 位。
- 接力码只供接收端查找本地歌曲，无身份认证效力。不得把码写入工具参数、历史、日志或设置。助手先调用 `Handoff.request`，识别到码就把它交给临时接收窗口。工具只可打开窗口。

## 校验与失败处理

| 输入或状态 | 预期结果 |
| --- | --- |
| 清空搜索后迟到的上一轮结果 | 忽略结果，保留对应来源的目录和滚动位置 |
| 切换统计范围或离开报表后旧查询返回 | 取消之前的查询，仅在范围和曲库仍匹配时展示 |
| 关闭助手入口 | 保留 Ctrl + J 和「更多」菜单，移除按钮占位 |
| 旧版桌面库或磁盘断开 | v1 增加空扫描标记，根目录离线保留旧快照 |
| 系统媒体接口不可用 | 保留应用内播放，系统控制显示不可用 |
| 在线来源、未知时长、时长超过七天、进度越界 | 不生成接力码 |
| 错误前缀、输入超过 64 个字符或校验错误 | 返回 Invalid |
| 标题或艺人不匹配，或四舍五入后的时长相差超过 2 秒 | 不计入候选，无候选返回 Missing |
| 多个不同本地 ID 匹配 | 返回 Ambiguous，禁止猜测版本 |
| 曲库、队列版本、当前项或可用性变化 | 拒绝旧预览，提示重新查找 |

## 场景

- 先浏览专辑中段，搜索仅有一个结果的关键词，再清空。完整专辑列表应回到刚才的阅读位置。键盘定位当前播放时则清空筛选，进入本地歌曲页或在线队列。
- 已有目标时优先保留当前重复项，否则跳到首个匹配项。没有目标时追加到本地队尾。空队列从单曲开始。
- 接收方队列中包含在线曲目时，预览必须提示替换。只有用户确认后才切换到单曲本地队列。
- 预览后删除曲目、修改输入、替换队列或关闭对话框时，原操作不能继续修改播放器。发送方播放状态始终独立。

## Windows 卸载

- [独立助手](../../../desktop/src/windows/uninstall)仅用 MSI 的 UpgradeCode 和系统登记信息识别当前用户的唯一安装，核对名称、发布者和版本。禁止从注册表执行命令行、静默卸载、修改卷权限或清除回滚文件。
- `AmiUninstall.exe --check <版本> [产品码]` 和 `--check-absent` 只读。查询失败、安装不唯一或产品不符都必须失败，不能把查询失败当作已卸载。交互式卸载仍由用户确认。单独编译可在仓库根运行 `dotnet build desktop/src/windows/uninstall/AmiUninstall.csproj -c Release -o artifacts/Windows/helper -p:BaseIntermediateOutputPath=../../../build/uninstall/obj/`。
- 每个 Windows MSI 上传前必须移除临时下载文件，按已验证的产品码卸载，检查程序目录及登记清理、个人数据标记保留。复用 PR 时保留这一检查。完整验证还需从自选目录的低版本升级。离线回归命令为 `pwsh -NoProfile -File desktop/src/test/windows/InstallerSmokeTest.ps1`，仅模拟故障流程，真实安装需 Windows。

## 取消登录窗口

`WindowsLoginBrowser.open` 在第一次写入握手信息时就可能被用户关闭。读写管道抛出 `IOException` 后先在监听协程内执行 `ensureActive()`，已取消就沿用取消语义，会话仍有效则重新抛出原异常。`LoginBrowserTest` 用阻塞到关闭的输出流复现握手取消，并用仍在运行的会话验证实际写入错误可见。

## 回归测试

- `AssistantTest` 断言按界面名称切换页面、主题和报表后队列不变。`DesktopNavigationTest` 验证导航、滚动还原、主题、小时读数与日期范围。用 `SlidingTabsTest`、`StudioTest`、`QueuePanelTest` 验证真实指针事件与语义操作。用 `CloudMusicTest` 检查切换云端歌单、专辑和喜欢时的异步隔离。Linux 桌面截图使用合成曲库，Windows 原生宿主、音频和媒体控件仍需在 Windows 验收。
- `LibraryTest` 检查旧库升级、短路径与断开目录、CUE、附属文件、取消、重复队列和歌单顺序。
- `ContinuityTest` 在重复队列中移动、撤销，并验证附属歌词修改和真正清空。`SystemMediaTest` 检查元数据、暂停后恢复、失效回调和回退。Windows Actions 在安装版和便携版运行 `--self-test`。
- `HandoffTest` 在两个目标上核对固定向量和上述匹配分支。`DesktopPlayerTest` 断言分轨位置只转换一次。`ExperienceChatHolderTest` 和 `AssistantTest` 断言用户输入的码不进聊天记录。`HandoffIntegrationTest` 检查确认前保持暂停、确认后追加并定位。

## 常见错误与修正

后台筛选时，当前输入可能先于结果刷新。用最新输入 `model.query.isBlank()` 切换列表状态会让上一批短结果重置原来的位置。应把结果与关键词一起交给界面。

```kotlin
val browsing = data.query.isBlank()
val gridState = if (browsing) grid else filtered
```

直接用发送方路径重建播放项会跨越设备授权边界，CUE 的绝对时间也可能在另一端再次加上起点。接收端用自己的曲库生成计划，在确认前重新读取当前曲库和播放状态。

```kotlin
reader.preview(library.songs, player.state.value)
// 用户核对后点击确认
val latest = model.repository.library.value
reader.confirm(latest.songs) { model.acceptHandoff(it, latest) }
```
