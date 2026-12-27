# AMI Windows 预览

Windows 10/11 x64 客户端与 Android 客户端独立运行。无需连接手机、旧 Windows 连接端、外置播放器或单独安装 Java。Windows N 版需要系统媒体功能包。预览版尚未配置 Windows 代码签名。

## 获取和使用

在 [Windows Actions](https://github.com/longzhousz/AMI-Android/actions/workflows/windows.yml) 选择通过检查的 main 提交，下载 AMI-Windows-x64 工件。解压后可用 MSI 安装，或将便携 ZIP 完整解压后运行 AMI.exe。请先对照 SHA256SUMS.txt 检查文件。下载测试工件需要登录 GitHub。

1. 选择音乐目录或拖入一个文件夹。先试播一首 MP3、WAV 或 FLAC。支持的格式取决于系统解码器。CUE 文件与音频保持在原目录，同名 LRC 文件可随歌曲导入。
2. 在曲库、专辑、艺人或本地歌单中播放。按时长排歌时可点选必选和排除项。通过队列可以调序、移除或撤销。迷你播放器可置顶。
3. 点击 AMI 助手试试「从我喜欢安排 30 分钟」「队列」「打开我的聆听」。本地播放指令无需密钥。使用「问 AI …」或确认翻译歌词后才会向所选模型发起请求，可能收费。
4. 网易云音乐使用独立的官方扫码登录会话。账号可用范围以来源授权为准。凭据受当前 Windows 用户的 DPAPI 保护。注销会清除该端登录和临时音频缓存。

| 快捷键 | 功能 |
| --- | --- |
| Ctrl + 空格 | 播放或暂停 |
| Ctrl + M | 静音或恢复静音前的音量 |
| Ctrl + ↑ / ↓ | 调节音量，每次 5 个百分点 |
| Ctrl + ← / → | 上一首、下一首 |
| Ctrl + Q / L / J | 队列、歌词、助手 |
| Ctrl + P | 展开或收起播放页 |
| Ctrl + K | 在本地音乐库定位当前歌曲，在线曲目则打开队列 |
| Ctrl + F | 聚焦本地搜索框，已登录网易云的在线页内聚焦在线搜索框 |
| Esc | 先清空搜索或关闭侧栏，再收起播放页 |

## 播放页与键鼠操作

点击底栏封面或歌名，或告诉助手「打开播放页」「收起播放页」。原页面的搜索、歌单和滚动位置会保留。滑动滚轮浏览歌词时会暂停自动跟随，点击「回到当前歌词」即可恢复。点带时间的歌词会定位到对应位置。只有源数据提供逐词时间时才显示逐词进度。无时间标记的歌词可自由滚动。翻译需单独确认。

点击本地列表表头的歌曲、艺人、专辑或时长，依次切换升序、降序和原始顺序。点击左侧编号图标可恢复。排序只影响当前列表，点击「播放全部」或「保存为歌单」才使用显示的顺序。助手可执行「音乐库按时长排序」「恢复音乐库顺序」「定位当前歌曲」。

拖动侧栏的高亮块，松开后切换页面。进度条在拖动中显示预览时间，释放时跳转。按方向键每次微调 5 秒，Home 与 End 可到达首尾。点歌曲总时长可切换剩余时长。播放进度与当前队列条目绑定，切歌后旧的拖动失效。

玻璃边缘采样专辑配色和模糊封面合成的小尺寸背景，文字单独绘制。缺少封面时按专辑生成固定插画。只在本次进程内缓存最近使用的本地缩略图，容量上限为 96 项。

## 音频设备和目录维护

在设置的「音频输出」里选择正在连接的耳机或扬声器。默认使用系统输出。选择只在本次运行中生效，音量和静音会保存在本机。播放中切换时先尝试打开新设备，再从已经播出的进度接续。设备不支持当前格式时仍可使用原输出。拔出已选设备后若播放停止，请刷新设备列表、选中可用设备并点播放。实际可选项由系统和 Java Sound 提供。

也可告诉助手「输出设备」「输出切换到 系统默认」「静音」「取消静音」。助手切换输出会先请求确认。

设置页的「重新扫描」检查已添加的目录，仅解析有变化的文件。音乐文件大小、修改时间、外部歌词、封面和 CUE 内容都会参与判断。可说「重扫音乐库」或「停止扫描」。点击停止会丢弃尚未提交的变化。目录不可用时保留上次曲库。移除目录会清理播放队列里的失效项，保留歌单中的待关联记录。若当前分轨的起止时间改变，会先暂停。

## 数据与边界

个人数据保存在 `%LOCALAPPDATA%\longzhousz\AMI`，独立于安装目录。两端分别扫描文件夹、保存登录与播放进度。通过设置页导出和导入 [ami.personal 备份](DATA_BACKUP.md) 进行手动合并。备份含听歌习惯与歌词，请妥善保管。不会导出密钥、登录信息、目录权限或音频文件。不复制 Android SQLite 数据库。重名且无法唯一匹配的曲目保留待关联状态。

桌面客户端使用独立的窗口布局、键鼠和播放引擎。Android 端的通知、原子岛、可编辑移动页面、SAF 授权和外部 Agent Bridge 仍由手机端负责。桌面助手优先提供本地指令与显式模型问答。Windows 首版的统计以累计时长和本地排行为主。

## 架构与开发

使用仓库 Wrapper、JDK 21 和 Android SDK 37。Android 构建变体、应用 ID、证书和数据库版本保持原有约定。Kotlin 与 Compose 编译器使用同一版本，桌面的 Compose Multiplatform 依赖独立于 Android Compose BOM。

| 模块 | 职责 |
| --- | --- |
| `:shared` 的 commonMain | 歌曲、播放契约、助手指令、选曲场景、查询、计时、歌词及队列恢复规则 |
| `:shared` 的 jvmCommonMain | 同时编译到 Android 和桌面 JVM 的文本规范化、统计、JSON、网络协议及模型客户端 |
| `:app` | Android Compose、Media3、SAF、WorkManager、AndroidKeyStore 及原有业务持有者 |
| `:desktop` | Compose Desktop、文件扫描、SQLite JDBC、Media Foundation 解码、Java Sound 输出、DPAPI 及 Windows 窗口 |

```sh
./gradlew spotlessCheck detekt :shared:desktopTest :shared:testAndroidHostTest
./gradlew :desktop:test :app:testDebugUnitTest :app:lintDebug
./gradlew :desktop:run
```

Linux 可做桌面 UI 和数据验证。直接播放 Windows 音频仍需 Windows。Windows Runner 使用自带 JVM 的应用镜像和 WiX 3 构建 MSI，先安装同一份代码构建的低版本测试包，再检查覆盖升级、启动及卸载后保留用户数据。命令为 `gradlew.bat :desktop:createDistributable :desktop:packageMsi`。通过 `AMI.exe --self-test` 使用临时库启动窗口，验证 Windows DPAPI 凭证读写和系统解码。WAV、MP3 与 FLAC 测试使用合成静音，不能代替真实设备听感。发布前另测系统媒体键、125% 和 200% DPI、蓝牙切换、长时间播放和真实账号。保留 MSI 的 upgradeUuid，升级时递增三段式版本号。

初期仅上传 Actions 工件。后续独立发布采用 `windows-v*` 标签并设置 `make_latest: false`，保证 Android 更新器仍能读取最新 Android 正式版。
