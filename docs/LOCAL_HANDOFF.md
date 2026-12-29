# AMI 当前交接

双端迁移已接入 Kotlin Multiplatform。Android 保持原有构建变体。桌面端在 Windows Actions 编译和打包，开发、回归入口及功能边界见 [Windows 与共享模块](WINDOWS.md)。
公开安装包、版本和校验值见 [GitHub Releases](https://github.com/longzhousz/AMI-Android/releases)。Android 公开版包名 `com.longzhousz.ami.music`，最低 Android 13。同签名的 0.6.x 可直接覆盖安装。从旧公开版 0.4.4 迁移时，请在旧应用导出备份，在新应用导入并重新授权音乐目录。见[备份与恢复](DATA_BACKUP.md)。助手独立测试包为 `com.longzhousz.ami.assistanttest`，版本 `0.5.16-test / 74`。

## 当前方向

双端助手可以按来源查歌、核对版本和询问本机聆听统计。「AI 选歌」首次只发送编辑好的要求，换一组时再附上最近推荐的曲名和艺人，最多十首。选参考曲先填草稿，播放前查真实版本。Android 明确要求只看或预览时会限制工具调用，Windows「追问 AI」只带当前一轮问答。见[双端助手契约](../.trellis/spec/backend/assistant-discovery.md)、[Android 使用说明](USER_GUIDE.md#用-ai-选歌)和 [Windows 快捷指令](WINDOWS.md#助手的快捷指令)。

AMI 的应用内助手支持查歌与选曲、播放与队列控制、按来源设置红心、网易云曲库与发现、离线歌单和网易云自建歌单。指定加歌顺序时，助手在添加后自动读回，按需重排并再次核对。可以从本周聆听记录预览歌单草稿，确认后写入，取消或部分失败后核对余下项目。歌词翻译、统计、授权重扫与缓存沿用原生持有者。登录、备份恢复、文件夹授权与安装更新由原生界面接续。外部 Agent 仍通过 SAF Bridge 交换文件，旧动作沿用原格式。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [Agent Bridge](AGENT_BRIDGE.md)

「设置 → 账号」管理网易云登录，以及 AMI Test 的 QQ 音乐个人 Skills Key。「设置 → AMI 助手 → 模型厂商」提供 20 家厂商的 21 个服务入口，腾讯新旧平台分别配置。助手与歌词翻译可分别选择模型，凭据按厂商加密保存。同页还可管理助手按钮、翻译风格与外部自动化。助手按钮默认关闭。QQ 音乐搜索结果可打开对应的官方歌曲页，歌曲的登录、权益和播放由 QQ 音乐页面处理。[模型设置](USER_GUIDE.md) · [QQ 接入核对](../.trellis/tasks/archive/2026-12/11-30-ami-qq-music-provider/verification.md)

Android 和 Windows 共享中文数字、全角数字和播放时间解析，支持「跳到一分二十五秒」「后退一分半」。Windows 助手可以按「半小时」「一刻钟」排歌，支持队列与歌词结果点选、翻页、按歌名加入队列和按序号移动。Ctrl + Q 打开[播放队列](WINDOWS.md#编辑播放队列)，支持筛选、拖动和单步撤销。Ctrl + J 聚焦输入框，Ctrl + B 打开[听歌按钮](WINDOWS.md#听歌按钮)。两端共享听歌按钮的生成和存储格式，Windows 使用本地曲库和独立文件。

Windows 已支持增量扫描、独立迷你窗口、桌面歌词、沉浸播放页、音频设备选择与系统媒体键。Android 和 Windows 可用[接力码](USER_GUIDE.md#android-与-windows-接力播放)在两台设备间继续播放本地歌曲，发送端保留原有播放状态。匹配、重复项选择和过期检查放在共享层，界面与播放器适配各端独立实现。

## 验证范围

`0.6.6` 修复了收起搜索后本地曲库跳回列表顶部的问题，也保留了在网易云网络搜索中打开的未收藏专辑。个人搜索恢复时保留原词和结果模式，键盘保持收起。搜索框下方的文字随玻璃背景模糊，已输入的歌曲名和清空按钮可分别被读屏定位。[搜索与升级验收](../.trellis/tasks/archive/2026-12/12-02-interface-model-providers/verification-066.md)

`0.6.5` 可为具体助手型号单独关闭工具调用，让仅支持文字的自填部署正常聊天。窄分屏弹出键盘时，型号、翻译风格、密钥与体验名称优先显示正在编辑的内容。新包沿用 0.6.4 证书，已在专用模拟器直接覆盖 58 → 59。[型号能力、分屏与升级验收](../.trellis/tasks/archive/2026-12/12-02-interface-model-providers/verification-065.md)

`0.6.4` 修复了分屏中透明顶栏与背后助手图标叠印、长曲名加入对话后被截断的问题。助手与翻译共用厂商模型目录并分别选型，翻译连接测试使用当前翻译型号，密钥替换失败后可接着原对话继续聊。同签覆盖 57 → 58 后，原小米 MiMo 配置与首次安装时间均保留。[分屏、凭据和模型设置验收](../.trellis/tasks/archive/2026-12/12-02-interface-model-providers/verification-064.md)

`0.6.3` 修复曲库和收藏来源切换后双击回顶的问题。56 → 57 同签升级保留了首次安装时间、目录授权与 52 首合成曲目。相同深列表上真实双击，0.6.2 为 0/10，0.6.3 为 10/10；跨标签单击仍保留阅读位置。[真实触摸与升级验收](../.trellis/tasks/archive/2026-12/12-02-interface-model-providers/verification-063.md)

`0.6.2` 收起了布局编辑列表中的重复信息，保留同名组件的区分和详情标识。来源与控件开关支持整行点击。专辑时长、选中曲名、艺人和下一行歌词的实测对比度均提高。最终签名包从 55 直接覆盖至 56，冷启动后读回原厂商和手动模型。[升级、编辑器和对比度验收](../.trellis/tasks/archive/2026-12/12-02-interface-model-providers/verification-062.md)

`0.6.1` 修复了登录旋转、翻译风格草稿、密钥保存失败后的重试，以及设置开关、单选项、年日历和长模型目录的交互。已在专用模拟器从 54 同签覆盖至 55，升级后仍能访问原合成曲库。模型回放覆盖 21 个入口的聊天与翻译，以及支持工具的 17 个入口的工具往返。本轮使用合成凭据，线上账号权益和真实模型效果留待实测。[审查与验证记录](../.trellis/tasks/archive/2026-12/12-02-interface-model-providers/verification.md)

`0.5.0` 支持在本地和网易云专辑内长按歌曲，连续加入同一段助手对话，再按选择顺序建单。助手标题随正文滚动，已选曲目可以在同一面板核对或移除，体验保存与删除成功提示会自行消失。306 项 JVM 和 356 项 API 36 模拟器仪器测试通过。原版 0.4.4 同签覆盖升级后保留了旧收藏和目录授权，交付包实际选歌建单的曲序已从导出的备份核对。[本轮升级和界面验收](../.trellis/tasks/archive/2026-12/12-02-album-chat-selection/verification.md)

`0.5.15-test / 73` 修复了展开个人搜索时指南针和取消键移位的问题。助手能按曲目或专辑先查个人曲库、红心与收藏，再查网络目录，也能按歌名同轮播放唯一匹配的曲目。面板从顶部中央把手收起，向下阅读时会收标题，本轮新说明直接显示。命名体验支持长按删除，深色管理页从设置和播放器两个入口均已按实际像素核对。300 项 JVM 测试及 API 36 专用模拟器的 352 项完整仪器测试通过。交付的优化包从助手输入框点播合成曲目后，系统媒体会话显示播放中，全屏播放器进度从 0:17 前进到 0:21。测试安装已从 72 同签覆盖到 73，设备读回的 APK 与交付文件一致。[八项验收与测试范围](../.trellis/tasks/archive/2026-12/12-02-ami-search-playback-panel/verification.md)

`0.5.14-test` 在原生本地曲库支持将「本地／网易云」与「专辑／歌曲」两行换位。助手和「我的体验 → 编辑布局 → 曲库」共用同一项编辑，支持预览、取消、保存及撤销。71 → 72 同签覆盖后已在优化包验证实际换位、搜索聚焦与过滤、未保存预览冷启丢弃、命名布局冷启保留，以及在同一编辑器内连续关闭并恢复两个来源。JVM 292/292、API 36 专用模拟器完整仪器 343/343 通过。此版同时修复从账号页返回原页面的导航。Debug 在专辑和播放器两条入口均验证了进程重建后一次返回，最终优化包另从曲库登录入口完成相同的进程恢复与返回。[曲库顶部与账号返回验收](../.trellis/tasks/archive/2026-12/12-02-ami-library-header-layout/verification.md)

`0.5.13-test` 支持从默认播放器长按喜欢、上一首、播放或暂停、下一首，然后用助手或手动菜单预览位置调整。JVM 287/287、API 36 专用模拟器完整仪器 337/337 通过。优化包从 70 号同签升级后保留原收藏、暂停状态与旧命名体验；未保存预览在冷启动时恢复默认。TalkBack 开启触摸探索时已验证系统长按动作。[现场编辑验收](../.trellis/tasks/archive/2026-12/12-01-ami-player-direct-edit/verification.md)

`0.5.12-test` 已合入播放器、助手及曲库等页面的可编排组件、组间距与材质，以及保留草稿和阅读位置的助手下拉收起。JVM 283/283、API 36 专用模拟器关键路径 58/58、完整仪器 331/331 通过。优化包在合成安装上完成从归档 69 的同签覆盖升级和冷启动。构建与像素结果、截图和未测范围见[界面编排集成验收](../.trellis/tasks/archive/2026-12/12-01-ami-composable-interface/verification-integration.md)。

`0.5.11-test` 合入架构基线、动作路由、曲库一致性、播放队列恢复和界面连续性。仓库质量门通过，JVM 261 项，API 36 专用模拟器定向仪器 164 项。独立复跑了撤权拦截、旧消息阅读锚点、Media3 切换在线队列后的跨进程恢复，以及横屏 200% 字号和 TalkBack 设置焦点。

从 `0.5.10-test / 68` 同签名覆盖升级，原授权测试安装保留首次安装时间，网易云仍显示已登录，QQ 音乐及 DeepSeek 的 Key 仍显示已加密保存。合成安装核验 schema 7 → 8、SAF 授权、收藏、手排曲序、混合队列和备份内容。界面验收已按现有证据结项。真机帧时序、耗电、听感、原子岛及完整 TalkBack 播报未实测。[界面验收归档](../.trellis/tasks/archive/2026-12/12-01-ami-ui-continuity/verification.md) · [五分支集成验收](../.trellis/tasks/12-01-ami-architecture-optimization/verification.md) · [账号和助手设置验收](../.trellis/tasks/archive/2026-12/12-01-ami-account-assistant-settings/verification.md)

`0.5.9-test` 使用真实个人 Key 查回 QQ 音乐歌曲，并在官方页面验证所选的《Hotel California (Live On MTV, 1994)》起播。原生播放和个人曲库读取缺少授权，QQ 接入子任务以「无法完成」归档。[QQ 音乐验收](../.trellis/tasks/archive/2026-12/11-30-ami-qq-music-provider/verification.md) · [能力覆盖表](../.trellis/tasks/archive/2026-12/11-30-ami-agent-capabilities/coverage.md)

2026-12-01 在独立 API 36 模拟器上使用专用账号和真实 DeepSeek 对话验收网易云歌单。0.5.8-test 按第 2 首、第 1 首加入临时歌单，原生核对回执与独立远端读回一致，临时歌单已清理。建单、改名、加减歌曲、显式重排与删除确认另有上一版记录。[有序加歌回归](../.trellis/tasks/archive/2026-12/11-30-ami-agent-capabilities/verification.md#2026-12-01-指定加歌顺序回归) · [网易云初验](../.trellis/tasks/archive/2026-12/11-30-ami-netease-playlists/verification.md)

历史版本 `0.6.6` 的文件摘要和升级核对见[验收记录](../.trellis/tasks/archive/2026-12/12-02-interface-model-providers/verification-066.md)。签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。新包名首次启用时的数据边界见 [0.6.0 验收](../.trellis/tasks/archive/2026-12/12-02-music-package-060/verification.md)。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
