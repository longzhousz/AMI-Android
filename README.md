<img align="right" src="design/ami-icon.svg" width="80" alt="AMI">

# AMI · Agent Music Interface

**AMI 是一款以「AMI 助手」为核心的 Android 和 Windows 音乐应用。** 你用自然语言说想做什么，助手可以替你查曲库、控制播放、整理歌单，甚至调整播放器界面。它能从你刚才选中的歌曲、正在看的页面或上一轮的查询结果接着做事。完成一次操作后，对话里能看到结果，播放器里也能看到实际发生的变化。

**[下载 Android 版](https://github.com/longzhousz/AMI-Android/releases/latest)** · [Windows 预览](docs/WINDOWS.md) · [使用指南](docs/USER_GUIDE.md) · [English](#english)

适用于 Android 13 及以上，无广告，无需 root 或连接电脑。在「设置 → AMI 助手」打开「显示助手按钮」，即可从曲库、专辑、播放页或设置进入同一段对话。联网对话使用你选择的模型和密钥，助手与歌词翻译可以分别选型。[模型与助手设置](docs/USER_GUIDE.md#ami-助手与我的体验)

## 为什么以助手为核心

触摸很擅长表达**你指的是哪一个**。在一张现场专辑里长按某首歌，选「添加到对话」，就已经指明了录音版本。语言很擅长表达**你希望接下来发生什么**。「把这些歌整理成歌单」可以引用刚才跨专辑挑出的全部曲目。「把第 2 首、第 1 首按这个顺序加到晨跑歌单」则同时指定了对象、目的地和顺序。用户可以在界面和对话之间交替操作，做到一半也能亲手接过来。

这决定了 AMI 的架构。设计一个可供 Agent 调用的音乐动作时，开发者需要定义动作接受什么对象、当前账号能否执行，以及调用方怎样知道操作已经完成。AMI 把这些问题落实到 Android 端的接口。模型负责理解意图和选择下一步，应用负责判定这一步是否可行、执行它，并报告结果。

## 从一句话到一次原生操作

```mermaid
flowchart TD
    Chat["AMI 助手 · Chat"] --> Turn["对话运行时 · Kotlin"]
    Turn <-->|"上下文、工具调用与回执"| Model["所选模型 · Model API"]
    Turn --> Runtime["动作分发 · ExperienceRuntime"]
    Runtime --> Music["音乐能力内核 · HarnessKernel"]
    Runtime --> Layout["布局状态 · ExperienceStateHolder"]
    Bridge["外部 Agent · Agent Bridge"] --> Music
    Bridge --> Native["原生播放与曲库 · Media3 / Library"]
    Music --> Native
    Touch["手动操作 · Touch"] --> Native
    Layout --> Compose["原生界面 · Jetpack Compose"]
    Native --> Compose
```

### 1. 助手先确定「这首」「这页」指什么

发送消息时，`ExperienceRuntime` 读取当前页面、布局修订号、长按选中的组件、可见音乐来源，以及已经展示给用户的搜索结果。`ExperienceChatHolder` 把与这轮相关的信息、按顺序排列的选曲和对话历史交给模型。比如查到同名的录音室版和现场版，模型收到的是带批次和序号的候选项，以及歌名、艺人、专辑和可用性。手机端保存序号与实际曲目的对应关系，所以「第二首」可以精确指向刚才展示的版本。换号、引用过期或授权撤销时，原生层会拒绝使用旧引用。[页面上下文](app/src/main/java/com/longzhousz/ami/ExperienceRuntime.kt) · [曲目引用](app/src/main/java/com/longzhousz/ami/core/harness/HarnessReferences.kt)

### 2. 自然语言进入一个有回执的工具调用循环

工具有名称、用途和 JSON 参数结构。正式版用 Kotlin 协程驱动一轮对话。模型可以先请求查询，手机执行后把结果连同原调用 ID 送回，模型再根据结果选曲、请求写入或回答用户。查询、执行和结果可以在同一条用户指令下连续发生。对独立完成的操作，应用也可以直接向用户展示原生回执。一轮最多发出 7 次模型请求、执行 16 次工具调用。同一轮里重复请求相同的修改会复用已有回执。

不同模型服务的消息格式由客户端适配。对支持工具的型号，AMI 提供当前可用的工具。纯文字型号只参与对话。部分明确指令可以直接在本机执行，例如长按选曲后发送「把这些歌整理成歌单」。本地建单可以离线完成。混选时按来源分别建单，写入网易云需要登录和联网。[对话编排](app/src/main/java/com/longzhousz/ami/ExperienceChatHolder.kt) · [Kotlin 执行循环](app/src/main/java/com/longzhousz/ami/ExperienceTurnRuntime.kt) · [模型协议适配](app/src/main/java/com/longzhousz/ami/data/ExperienceChatApi.kt)

### 3. 音乐能力由应用声明，结果由实际状态核验

`HarnessKernel` 是 AMI 的音乐操作内核。本地曲库、网易云与播放控制分别注册自己支持的动作。每项动作声明参数和结果类型、属于读取、播放还是写入，以及是否需要用户确认。内核按调用方、账号和当前授权查询或分发能力。回执区分已完成、已提交、失败和等待确认。以播放为例，应用先准备曲目，提交前复查权限和目标。播放器接受请求时回报「已提交」，随后由播放状态报告是否真正起播。触摸界面也读写这个播放器和曲库，Compose 通过只读状态流显示变化。[音乐操作契约](.trellis/spec/backend/harness-kernel.md) · [内核实现](app/src/main/java/com/longzhousz/ami/core/harness/HarnessKernel.kt) · [原生状态管理](docs/ENGINEERING.md)

写入的完成条件取决于具体动作。按指定顺序加歌时，AMI 写入后重新读取歌单，必要时调整顺序再读一次。仍然无法核实时，对话会显示核对失败。删除歌单需要用户确认。这样，模型在下一步拿到的是应用观察到的结果，用户也能据此决定是否继续。[歌单执行与曲序核对](app/src/main/java/com/longzhousz/ami/core/harness/PlaylistSession.kt)

### 4. 自然语言也可以编辑界面

布局本身是结构化数据。助手可以读取组件目录与当前排列，再通过 `edit_layout` 提交一组修改。Android 端按目标页面、组件支持的属性和布局修订号校验，由 Compose 渲染预览。你可以试用、撤销，或命名保存。预览期间如果你已经换页或改过布局，旧请求不能覆盖刚做的编辑。

保存的是原生组件和它绑定的动作。例如把「再听这句」放到歌词下面，日后每次按它，播放器都会读取当时那一句的时间。一个用自然语言设计的按钮，保存后可以离线反复使用。[布局工具](app/src/main/java/com/longzhousz/ami/ExperienceTools.kt) · [预览、保存与撤销](app/src/main/java/com/longzhousz/ami/ExperienceStateHolder.kt)

### 5. 外部 Agent 也有原生入口

应用内助手通过模型工具发起操作。外部脚本和 Agent 可以使用 **Agent Bridge**。你在 Android 上授权一个交换文件夹、生成令牌并选择允许的操作。AMI 在前台读取 JSON 请求，检查令牌、权限和参数，执行后把结果写回该请求的结果文件。两种入口各自管理工具和授权，在支持的音乐操作上复用同一套原生能力。登录、文件夹授权与安装更新由用户在原生界面完成。[Agent Bridge 协议与请求示例](docs/AGENT_BRIDGE.md)

## 音乐本身

- **本地唱片和在线收藏。** 选一个音乐文件夹，就能浏览 FLAC、MP3 等本地文件。整轨录音配上 CUE 索引也能逐曲播放。登录网易云后，可以浏览收藏专辑、自建歌单与红心歌曲，或打开私人 FM。
- **歌词和译文。** 有逐字时间轴时，歌词会随歌声亮起。点一句可以重听，长按翻译按钮可以选择已有译文，也可以用自己选的模型按需翻译。
- **聆听记录。** 周报、月报和年报在手机上生成。想留下这一周的音乐，可以让助手按实际聆听记录列出歌单草稿，核对其中的版本和顺序再保存。[我的聆听](docs/MY_LISTENING.md)

网易云接入使用非官方兼容协议。可播放曲目与音质取决于账号、会员、地区和曲目授权。

## English

**AMI (Agent Music Interface) is a music app for Android and Windows built around the AMI Assistant.** Tell it what you want to do in everyday language. It can search your library, control playback, organize playlists and change the player layout on your behalf. It can refer to the recording you just picked, the page you're looking at or a result from an earlier turn. Its actions change the library and player you use by hand.

**[Download for Android](https://github.com/longzhousz/AMI-Android/releases/latest)** · [Windows preview](docs/WINDOWS.md) · Android 13 or newer · Ad-free · No root or desktop companion required. Enable the assistant button in Settings. Online conversations use your chosen provider and API key. Chat and lyric translation can use different models.

### Why build around an assistant?

Touch identifies *which recording you mean*. Language describes *what you want done with it*. Pick particular performances as you browse several albums, then ask the assistant to put them in a playlist. Or refer to the second and first entries in its search results and ask it to append them in that order. You can move between touch and conversation without having to identify those recordings again.

That interaction places specific demands on the app. Each music operation needs a way to identify its target, check whether the caller can act on it, and report what actually happened. AMI gives the agent native interfaces for those steps. The model interprets the request and chooses its next tool. Android owns the objects, permissions, execution and results.

### How the assistant works

1. **Ground the request in the current session.** At send time, `ExperienceRuntime` reads the current page, layout revision, selected component, visible music sources and search results already shown to the user. `ExperienceChatHolder` adds the relevant conversation and ordered track attachments. Search results give the model display metadata, a batch ID and numbered entries. The device resolves “the second one” to the exact recording from that batch. Account changes, expired references and revoked access invalidate the selection. [Page context](app/src/main/java/com/longzhousz/ami/ExperienceRuntime.kt) · [Object references](app/src/main/java/com/longzhousz/ami/core/harness/HarnessReferences.kt)

2. **Run a bounded tool loop on Android.** Each tool has a name, a purpose and a JSON parameter schema. A Kotlin coroutine runs the model's calls in order, associates each native result with its call ID, and supplies the result on the next model request when another step is needed. A completed action can also end the turn with a native receipt. One turn allows up to seven model requests and sixteen tool calls. Repeating an identical mutation within the turn reuses its recorded result. Provider adapters handle the model's wire protocol. Text-only configurations omit tools. A few explicit instructions run locally, including **把这些歌整理成歌单** (“make a playlist from the selected tracks”). This works offline for local music. A mixed selection creates a playlist per source, and NetEase writes require a network connection and login. [Conversation orchestration](app/src/main/java/com/longzhousz/ami/ExperienceChatHolder.kt) · [Turn loop](app/src/main/java/com/longzhousz/ami/ExperienceTurnRuntime.kt)

3. **Execute through registered music capabilities.** Local music, NetEase and playback controls register the operations they support with `HarnessKernel`. Each operation declares typed inputs and results, its effect (read, playback or write), and any confirmation requirement. The kernel checks the caller, account and current grants. Its receipts distinguish completed, submitted, failed and pending confirmation. A playback request can prepare the target, recheck it at commit, then hand it to the native player. Media3 reports when playback actually starts. For an ordered playlist addition, AMI reads the track order back, reorders if needed and checks again. Deleting a playlist requires confirmation. Compose observes the same native state that these operations change. [Capability contracts](.trellis/spec/backend/harness-kernel.md) · [Playlist execution](app/src/main/java/com/longzhousz/ami/core/harness/PlaylistSession.kt)

4. **Edit the interface through native components.** The assistant can inspect the component catalog and current layout, then submit a batch of edits with `edit_layout`. Android validates the target page, supported properties and layout revision. Compose renders the preview. You can try it, undo it or save it under a name. A saved *Replay this line* button reads the current lyric timestamp each time you tap it, so the interaction you designed by conversation keeps working offline. [Layout tools](app/src/main/java/com/longzhousz/ami/ExperienceTools.kt) · [Layout state](app/src/main/java/com/longzhousz/ami/ExperienceStateHolder.kt)

5. **Connect an external agent.** Agent Bridge accepts JSON requests through a folder you authorize in Android. You issue a token and grant action permissions. While AMI is in the foreground, it reads requests and writes a result file for each one. The Bridge and the in-app assistant have distinct interfaces and authorization rules. Supported music operations reach the same native services. Login, folder grants and update installation stay in the native UI. [Agent Bridge protocol](docs/AGENT_BRIDGE.md)

### Listening

Browse local albums, including single-file recordings indexed by CUE sheets, alongside NetEase albums, playlists and likes. Follow word-timed lyrics when available, tap a line to hear it again or translate lyrics on demand. Weekly, monthly and yearly listening reports are generated on the phone. NetEase uses an unofficial integration and playback follows the account's subscription, regional availability and track permissions.

## 项目与反馈 · Project links

[反馈与建议 / Issues](https://github.com/longzhousz/AMI-Android/issues) · [项目文档 / Docs](docs/README.md) · [备份与迁移 / Backup and migration](docs/DATA_BACKUP.md) · [本地构建 / Build](docs/LOCAL_DEVELOPMENT.md) · [第三方说明 / Notices](docs/THIRD_PARTY_NOTICES.md)

AMI Android 源自 [AMI](https://github.com/longzhousz/AMI) 的 Android 项目，现作为独立应用维护。

## 许可证 · License

AMI Android 项目代码采用 [MIT 许可证](LICENSE)。第三方组件的许可见 [第三方说明](docs/THIRD_PARTY_NOTICES.md)。

AMI Android project code is licensed under the [MIT License](LICENSE). See the [third-party notices](docs/THIRD_PARTY_NOTICES.md) for the applicable third-party licenses.
