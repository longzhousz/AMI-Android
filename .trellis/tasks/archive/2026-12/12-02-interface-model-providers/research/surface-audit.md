# Research: AMI 原生界面清单与 Impeccable 静态审查

- Query: 从 Android 用户实际可以走到的入口反查页面、浮层、可编辑布局和系统接续，找出可定位、可复测的界面问题。
- Scope: 仓库原生源码。基准是 0.6.0（54）MusicPreview；另标出受构建开关限制的功能。设备画面、像素与操作证据由总任务单列。
- Date: 2026-12-02

## Findings

**平台一致性判定：原生 Android。** 主要页面使用 Compose 和 Material 3，文件授权、通知权限、安装器、日历和系统返回均有 Android 入口。定制的玻璃材质是 AMI 明确的产品设计。登录、开关、单选和业务草稿的具体问题列在下表。

| Impeccable 原生审查维度 | 源码初评 | 依据 |
| --- | --- | --- |
| 可访问性 | 2/4 | 主导航包含选中状态和刷新动作，歌词行可读。多个设置开关缺少独立可操作节点的名称。 |
| 性能 | 3/4 | 曲单、队列、长对话和编辑器都有惰性列表，封面取色在 IO 上进行。模型清单的手动模式一次组合全部行。未测帧时序。 |
| 主题与外观 | 3/4 | 浮层共享材质与前景角色，播放器有独立沉浸主题。多个图表辅助颜色固定，主题与高对比模式还需量像素。 |
| 平台交互 | 3/4 | 安全区、弹窗和返回有原生处理。官方登录宿主重建时重新清理登录网页状态。 |
| 适配性 | 2/4 | 助手为键盘压缩和系统字号让位。普通设置弹窗缺少配置重建恢复，编辑区和极小图表触点需要后续处理。 |
| 总计 | 13/20 | 仅为 0.6.0 源码结构初评；实际对比度、TalkBack 语音与真机表现单独取证。 |

以下文件默认位于 `app/src/main/java/com/longzhousz/ami/`。行号对应本次审查基线。

### 确认问题及复测

| 编号 | 级别 | 位置与观察 | 实施与验收 |
| --- | --- | --- | --- |
| U1 | P1 平台交互 | `NeteaseLoginActivity.kt:18,62` 每次重建都调用 `removeAllCookies` 后重新加载登录 URL。Manifest 沿用正常的 Activity 重建。旋转或分屏时，已进行到第二步的官方登录会话被清理。 | 仅为新启动的登录清理上次会话；配置重建期间在应用内保留本次页面与会话。复测先用合成页面进入第二步、设置合成会话、旋转并继续，取消后发起全新登录仍需隔离。真实账号登录留给已授权设备。 |
| U2 | P1 可访问性 | `ui/SettingsScreen.kt:611,642` 的外部调用总开关及九项权限，标签是独立的 Text，实际 Switch 没有名称。点击文字不会触发。翻译模型的自动更新开关也沿用兄弟 Text 和 Switch（`ui/TranslationModelDialog.kt:37`）。 | 参考 `ui/SettingsMenu.kt` 的 AssistantVisibilitySetting，在整行声明一个有名称、选中值、禁用状态及 48dp 最小高度的 Switch。使用合成语义树确认每个权限只有一个具名操作目标。点标签和点滑块分别只翻转一次；关闭总开关时权限仍能读到但禁止切换。 |
| U3 | P1 输入连续性 | `ui/SettingsScreen.kt:75–76,391–395` 保存当前设置子页，但弹窗路由和最长 3000 字的翻译风格草稿使用 remember。用户输入后旋转屏幕会关闭编辑并丢掉修改。正文 Column 也没有滚动，六行起的输入框、辅助说明及恢复默认操作在小高度存在空间竞争。 | 保存非敏感弹窗路由和风格草稿；密码输入只驻内存。用未保存的多行中文与系统键盘在竖屏输入、旋转、返回，验证正文滚动、光标与保存按钮可达，取消仍不写入。 |
| U4 | P2 可访问性 | `ui/SettingsScreen.kt:696–703` 的主题和音频缓存上限分别让外层 Row 和内层 RadioButton 响应点击，同一选项出现两个动作为不同语义节点。选中值属于子按钮，标签属于外层。 | 整行 selectable(Role.RadioButton)，内部仅绘制单选标记，父级作单选组；设置三个主题逐一检查 TalkBack 名称、当前选中项、单次触发和返回。 |
| U5 | P2 适配性 | `ui/ListeningCharts.kt:98–105,144–174` 将年历内每个月固定为 74dp 高，月内 4 到 6 行，日格命中高度约 11–17dp，月宽还只有整行约三分之一。TalkBack 自定义菜单已有每日期，但精细触摸选择全年某一天很困难。 | 年视图先选择月份，再以月视图选择日期，或给出等价的 48dp 列表/日期选取操作；保留概览密度。用大字体、窄屏及年末日期核对触摸和读屏的日期与详情一致。 |
| U6 | P2 性能 | `ui/TranslationModelDialog.kt:35,73–79` 在滚动 Column 中 forEach 组合全部手动模型行。以后非 DeepSeek 厂商可能返回大模型目录，该成本随目录长度线性增大。 | 用 200 个合成条目验证滚动、手动 ID 和已选项；只组合视窗附近行，限制远端清单长度，直接定位当前选择。 |
| U7 | P2 反馈 | `ui/SettingsScreen.kt:519–529` 在调用异步 `saveKey` 后立即关闭，写入失败时输入已被销毁。QQ Skills 同文件 548–589 行有可借鉴的保存中及保存失败反馈。 | 模拟密钥库写入/删除失败，错误在同一弹窗可见，原输入仍可修改并重试；成功后关闭，取消时清除输入。 |

计数 P0＝0，P1＝3，P2＝4，P3＝0。U2 的方向为 Impeccable harden，U3、U5 为 adapt，U4 为 polish，U6 为 optimize。优先修复 U1、U2、U3，最后用 polish 在真实渲染画面复看。

### 入口核对表

“检查”列是源码检查内容及对设备复测的要求，不代表每项已经真机或模拟器操作。登录、备份、清理、删除和写入一律使用独立合成夹具。

| 界面与操作 | 拥有源码 | 需覆盖的不同状态和检查 |
| --- | --- | --- |
| 冷启动、全局底栏、悬浮助手、迷你播放器及全局提示 | `MainActivity.kt:88`、`ui/AmiApp.kt:73,974`、`ui/ExperienceAppChrome.kt:71`、`ui/LiquidGlass.kt:253` | 无数据首屏、两种来源；切换三标签、双击刷新和长按原生动作；助手五种锚点、隐藏组件、播放/暂停，透明控件的命中与选中态。 |
| 本地曲库、专辑/歌曲、搜索与空态 | `ui/LocalLibraryScreen.kt:62,195,287,515`、`ui/LibrarySearchField.kt`、`ui/LibraryShelf.kt` | 未授权、无匹配、长关键字、快速清空、导入中、滚动返回；来源切换与助手入口同排时检查窄屏换行。 |
| 本地专辑、展开标题、动作菜单及曲序弹窗 | `ui/LocalLibraryScreen.kt:208`、`ui/LibraryCollectionDetail.kt`、`ui/ExpandableTrackHeading.kt`、`ui/AlbumTrackActions.kt:30`、`ui/ReorderDialog.kt:33` | 同名不同版本、喜欢与加入对话；三首以上测试箭头和拖动、取消与保存；200% 字号核对 64dp 固定曲序行内曲名。 |
| 本地我喜欢、封面墙与列表，网易云红心封面墙与列表 | `ui/FavoritesHero.kt:28,35,106`、`ui/LocalLibraryScreen.kt:287`、`ui/OnlineLibraryScreen.kt` | 0/1/多封面，深浅封面、正文对比、来源隔离、分页，开关助手/底栏。 |
| 网易云曲库、专辑/自建歌单列表、专辑/歌单详情、收藏与加载更多 | `ui/OnlineLibraryScreen.kt:498,1100,1136,1176`、`ui/LibraryCollectionDetail.kt` | 登录前后、加载/失败/重试、无网、回退、账号切换、已喜欢/提交中、精确歌曲对象与滚动位置。 |
| 网易云个人搜索、公开检索结果、发现入口、官方曲目页与外部账号页 | `ui/OnlineLibrarySearch.kt:72,99,129,158`、`ui/PublicAlbumResults.kt:21`、`ui/OnlineLibraryScreen.kt:1017`、`NeteaseLoginActivity.kt:18` | 键盘和系统返回、查询无结果、从结果进入专辑再返回、失败重试；QQ 仅在支持构建走官方外部页面，登录宿主重建见 U1。 |
| 播放器封面、歌词舞台、更多、循环模式、翻译、随机及播放队列 | `ui/PlayerScreen.kt:166,399,456,742,817,924`、`ui/LyricsStage.kt:156`、`ui/PlaybackQueueSheet.kt:59` | 暂停/播放、无歌词/逐行/逐字、译文开关、长曲名、播放进度不可拖及可拖；深浅封面、窄屏、横屏、动画关闭；队列切歌、下拉/返回。 |
| 助手正文、选曲明细、发送、工具回执与确认 | `ui/ExperienceAssistant.kt:160,275`、`ui/AssistantSelectedTracks.kt`、`ui/AssistantPanelDialog.kt:197` | 无 Key、运行中、取消/重试、同名选曲、键盘显示、旧消息阅读位置、提示超时；选择并移除后恢复原输入。 |
| 我的体验、命名保存、长按管理、删除确认、预览、撤销 | `ui/ExperienceAssistant.kt:784,852,958,972` | 空列表、重名、保存中、失败、删除取消/确认；焦点回到原组件或助手入口。校验高对比封面之上的玻璃菜单。 |
| 布局编辑与渲染 | `ui/ExperienceLayoutEditor.kt:39–54,119,151`、`ui/ExperienceComponentEditor.kt:28,138,198,301`、`ui/ExperienceLibraryScreen.kt`、`ui/ExperiencePlayerLayout.kt` | 分别遍历入口、曲库、导航、播放器、助手、收藏、专辑、曲目行、搜索、队列、聆听、设置 12 区；组件插入、移动、拖放、属性、删除、清空确认，预览/取消与自定义空白页。 |
| 设置首页与入口 | `ui/SettingsMenu.kt`、`ui/SettingsScreen.kt:132–254` | 账号、助手、歌词、本地、存储、更多，每个子页的系统返回与重入、应用主题、隐藏部分设置项；首页的检查更新和我的体验属于独立流程。 |
| 账号页、登录、QQ Skills | `ui/SettingsScreen.kt:166–171,295,534`、`NeteaseLoginActivity.kt` | 已连接/未连接、重新登录/退出、保存与删除密钥、错误、取消。QQ Skills 由构建与可用性开关决定。 |
| 模型、Key、连接测试、翻译风格、外部自动化、待确认写入 | `ui/SettingsScreen.kt:181–189,391,493,597,661`、`ui/TranslationModelDialog.kt:18` | U2、U3、U6、U7；输入/空/禁用/忙/失败，无用户密钥的合成夹具，恢复默认/取消，中英文长模型 ID。 |
| 歌词导入、本地音乐目录、通知、重扫、最近导入结果 | `ui/SettingsScreen.kt:196–214,327,406–432`、`MainActivity.kt:45–77` | SAF 选择文件/目录、系统取消、撤权、空目录、错误结果。停止扫描动作应辨认对应目录；检查键盘/系统权限窗口返回。 |
| 主题、存储缓存、备份/恢复、更多、隐私与历史 | `ui/SettingsScreen.kt:257–294,383,436–469,688`、`ui/UpdatePrompt.kt:58` | U4；缓存限额和清理、合成备份 SAF 导出与导入；历史长文滚动、更新提示稍后/安装、系统安装授权取消。 |
| 我的聆听总览、周/月/年、日期、歌曲与艺人榜、日历及详情 | `ui/ListeningStatsScreen.kt:51,140,183,212,253,359,634`、`ui/ListeningCharts.kt:32,85,133` | 空报告、多月、跨年、日历边界、条图与圆环、清除统计确认、关于和详情。条图及日历有自定义动作。年日历见 U5；艺人行在键盘/读屏下核对当前选择。 |
| 旧构建的电脑连接或手机网易云播放接续 | `ui/CloudMusicScreen.kt:43,104,317`、`PhonePlayerActivity.kt:36,70,113`、`ui/AmiApp.kt:667` | 区分构建开关；检查主机连接表单、断连、手机授权、无法开启帮助、打开第三方应用、返回本地。正式在线版不可用入口需标明。 |
| Android 系统媒体控件、vivo 媒体通知、通知权限、文件授权及安装器 | `AndroidManifest.xml:23–53`、`MainActivity.kt:21–77`、`playback/OriginOsMediaNotification.kt` | Android 可覆盖通知文字、可执行的媒体操作与回到播放器；vivo 原子岛、实际媒体手感及硬件流畅度需要实体机。SAF 与安装器属于系统，核对启动及返回 AMI。 |

### 设计规范与证据

- 产品设计依据为 `docs/UI_DESIGN.md`、`docs/PRODUCT_CONSTRAINTS.md`，工程界限为 `.trellis/spec/backend/quality-guidelines.md` 与 `.trellis/spec/backend/ami-experiences.md`。审查使用本机 Impeccable 4.13.0 的 `reference/audit.native.md` 和 `reference/android.md`。
- Android 可访问性核查采用具名操作节点、相邻目标的真实命中和清楚的选中态；文件内文字与同屏另一个裸开关相关联的视觉位置不能替代节点名称。工程中 `SettingsMenu.kt` 的 AssistantVisibilitySetting、`TranslationModelDialog.kt:121` 的单选语义、`ExperienceAppChrome.kt:90` 的自定义刷新动作均可复用。
- `PlayerBackdrop.kt:80` 在 IO 线程计算并缓存图片颜色；`PlaybackQueueSheet.kt:85` 与 `ExperienceLayoutEditor.kt:119` 采用惰性列表；`AmiMotion.kt:196` 暴露播放器窗格标题及关闭动作。这些路径可作为新增页面的基线。
- 建议设备顺序：先覆盖 U1/U2/U3/U4，再覆盖 0.6.0 所有入口的浅色正常字号；深色、200% 字号、横屏、折叠/平板分屏与真实焦点命中按屏幕路径建立证据。现场截图、设备型号、字体与方向均写在独立设备验收文件内。

## Caveats / Not Found

- 这是代码级审查，不附设备实测通过声明。未直接查看本轮所有屏幕的稳定渲染、未连接真机、未执行真实登录、未验证官方网页自身的颜色与读屏朗读。
- 应用支持按用户布局组合控件，可形成大量排列。固定入口清单与组件类型覆盖需要配合典型与边界布局验证，不宜将有限截图写成所有组合都通过。
- 各厂商设置 UI 尚未出现在此基线，后续需对各家的连接、模型选择、能否使用工具、凭据隔离与备选文案单独验收。
