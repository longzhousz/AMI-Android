<img align="right" src="design/ami-icon.svg" width="80" alt="AMI">

# AMI · Agent Music Interface

AMI 把手机里的唱片和网易云收藏放进同一座曲库。你可以点开封面听一张专辑，也可以把听到的几首歌先放进对话，等挑完了，再告诉助手想拿它们做什么。

**[下载 Android 版](https://github.com/longzhousz/AMI-Android/releases/latest)** · [使用指南](docs/USER_GUIDE.md) · [English](#english)

适用于 Android 13 及以上，无广告，无需 root 或连接电脑。

## 从几张专辑里，挑出一张歌单

想给朋友做张歌单时，你可能记得某个现场版特别好，却说不清它是哪一年录的。在 AMI 里，听到它就长按曲目，选「添加到对话」，然后继续逛下一张专辑。挑完后打开助手，说一句 **「把这些歌整理成歌单」**。你点过的具体版本和先后顺序会一起留下，AMI 写入后会读回曲序。

首次使用，在「设置 → AMI 助手」打开「显示助手按钮」。这条选曲建单指令在手机上就能执行，本地歌单断网也能建。混选本地和网易云曲目时，AMI 按来源各建一张，分别告诉你结果。写入网易云需要登录和联网。[选歌与歌单](docs/USER_GUIDE.md#从专辑选歌创建歌单)

## 把播放器改成自己听歌的样子

学一首外语歌时，试着对助手说 **「把歌词放在中间，下面加个『再听这句』按钮，先让我看看」**。预览里可以直接点那个按钮。它读取按下那一刻正在唱的歌词，跳回这一句的开头。用着顺手，就把这套布局命名保存，下次再打开。

换个时候，你也许只想安静地翻唱片。可以给本地专辑留出大封面，把不常用的入口收起来。布局也能手动编辑、撤销和切换。换一套界面，正在放的歌仍会继续。[编辑和保存体验](docs/USER_GUIDE.md#编辑和保存体验)

## 音乐本身

- **本地唱片和在线收藏。** 选一个音乐文件夹，就能浏览 FLAC、MP3 等本地文件。整轨录音配上 CUE 索引也能逐曲播放。登录网易云后，可以浏览收藏专辑、自建歌单与红心歌曲，或打开私人 FM。
- **歌词和译文。** 有逐字时间轴时，歌词会随歌声亮起。点一句可以重听，长按翻译按钮可以选择已有译文，也可以用自己选的模型按需翻译。
- **聆听记录。** 周报、月报和年报在手机上生成。想留下这一周的音乐，可以让助手按实际聆听记录列出歌单草稿，核对其中的版本和顺序再保存。[我的聆听](docs/MY_LISTENING.md)

## 助手怎样动得了这座曲库

AMI 用 Kotlin、Jetpack Compose 和 Media3 构建。手指点下一首、助手调整队列、脚本查询播放状态，面对的都是手机上正在播放的那个队列。几个入口共用播放和曲库状态，各自有明确的操作范围。

本地曲库和网易云分别声明能执行哪些音乐操作。以「把第 2 首加到歌单」为例，助手引用的是刚才展示给你的那条结果。AMI 核对来源、账号和访问权限，再执行写入，把实际曲序带回对话。布局编辑也复用原生组件和动作，所以保存下来的「再听这句」在离线时照样可以用。[音乐操作内核](.trellis/spec/backend/harness-kernel.md) · [状态管理](docs/ENGINEERING.md)

联网助手和歌词翻译可以分别选模型，支持 DeepSeek、阿里云百炼、Kimi、火山方舟等服务，使用你自己的密钥。[模型与助手设置](docs/USER_GUIDE.md#ami-助手与我的体验)

想接自己的脚本或外部 Agent，可以启用 **Agent Bridge**。你在手机上选定交换文件夹、签发令牌并授予权限，程序就能在 AMI 处于前台时提交 JSON 请求、读取执行结果。比如，先读出播放队列，再把指定歌曲移到下一首。登录和文件夹授权仍由你在原生界面完成。[Agent Bridge 协议](docs/AGENT_BRIDGE.md)

网易云接入使用非官方兼容协议。可播放曲目与音质取决于账号、会员、地区和曲目授权。

## English

**AMI (Agent Music Interface)** brings the records on your phone and your NetEase Cloud Music collection into one Android library. Open an album and listen, or set a few tracks aside in a conversation and decide what to do with them when you're done browsing.

**[Download for Android](https://github.com/longzhousz/AMI-Android/releases/latest)** · Android 13 or newer · Ad-free · No root or desktop companion required.

### Make a playlist as you listen

Say you're making a mix for a friend. You know which live recording belongs on it, even if you can't remember the year. Long-press that track, add it to the conversation, and carry on browsing. When you're ready, open the assistant and enter **把这些歌整理成歌单** (“make a playlist from these tracks”). AMI uses the recordings you picked in the order you picked them, then reads the playlist back to check the order.

Enable the assistant button in Settings first. This built-in command works without a model key, and local playlists work offline. A mixed selection creates one playlist per source. Writing to NetEase needs a signed-in account and a network connection.

### Give a listening habit its own layout

When you're learning a song, ask the assistant to put the lyrics in the middle and add a *Replay this line* button underneath. Try the preview while the track plays. Each tap uses the timestamp of the line you're hearing. Save the layout under a name and come back to it tomorrow. For browsing, you might prefer a shelf of large album covers. You can also edit layouts by hand and switch between them while the music keeps playing.

Local playback supports CUE-indexed album files. NetEase supplies your saved albums, playlists, likes, and personal FM. Lyrics can follow individual words where timing is available. AMI also builds listening reports on your phone, so you can turn a week's listening into a playlist and review the recordings before saving.

### How the pieces fit together

The touch interface, the assistant, and authorized scripts work with the same native library and Media3 player. Each music source declares the actions it supports. When you ask to add the second search result to a playlist, the assistant refers to the recording it just showed you. AMI checks its source, account, and permissions, writes the change, and reads the order back. Layouts reuse Compose components and playback actions, so a saved *Replay this line* button continues to work offline.

Choose separate models for online chat and lyric translation, using your own provider keys. For external automation, Agent Bridge exchanges JSON requests and results through a folder you authorize while AMI is in the foreground. You decide which operations to grant. NetEase playback uses an unofficial integration and follows the account's subscription, regional availability, and track permissions. [Music operation contracts](.trellis/spec/backend/harness-kernel.md) · [Agent Bridge protocol](docs/AGENT_BRIDGE.md)

## 项目与反馈 · Project links

[反馈与建议 / Issues](https://github.com/longzhousz/AMI-Android/issues) · [项目文档 / Docs](docs/README.md) · [备份与迁移 / Backup and migration](docs/DATA_BACKUP.md) · [本地构建 / Build](docs/LOCAL_DEVELOPMENT.md) · [第三方说明 / Notices](docs/THIRD_PARTY_NOTICES.md)

AMI Android 源自 [AMI](https://github.com/longzhousz/AMI) 的 Android 项目，现作为独立应用维护。
