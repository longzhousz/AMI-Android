# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线。助手测试版 **0.5.9-test / 67** 使用 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，可与原版并存。

## 当前方向

AMI 的应用内助手支持查歌与选曲、播放与队列控制、按来源设置红心、网易云曲库与发现、离线歌单和网易云自建歌单。指定加歌顺序时，助手在添加后自动读回，按需重排并再次核对。可以从本周聆听记录预览歌单草稿，确认后写入，取消或部分失败后核对余下项目。歌词翻译、统计、授权重扫与缓存沿用原生持有者。登录、备份恢复、文件夹授权与安装更新由原生界面接续。外部 Agent 仍通过 SAF Bridge 交换文件，旧动作沿用原格式。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [Agent Bridge](AGENT_BRIDGE.md)

AMI Test 的「设置 → 更多 → QQ 音乐 Skills」接受个人 Key。助手可在 QQ 音乐查歌，点结果进入对应的官方歌曲页。歌曲的登录、权益和播放由 QQ 音乐页面处理。[接入核对](../.trellis/tasks/11-30-ami-qq-music-provider/verification.md)

## 验证范围

`0.5.9-test` 的 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 已通过。JVM 235 项，API 36 专用模拟器 14 项定向测试通过。真实个人 Key 经助手查回 QQ 音乐歌曲。选中的《Hotel California (Live On MTV, 1994)》在 Chrome 打开对应的官方歌曲页，已验证网页起播。AMI 原生播放待授权。[QQ 音乐验收](../.trellis/tasks/11-30-ami-qq-music-provider/verification.md) · [能力覆盖表](../.trellis/tasks/11-30-ami-agent-capabilities/coverage.md)

2026-12-01 在独立 API 36 模拟器上使用专用账号和真实 DeepSeek 对话验收网易云歌单。0.5.8-test 按第 2 首、第 1 首加入临时歌单，原生核对回执与独立远端读回一致，临时歌单已清理。建单、改名、加减歌曲、显式重排与删除确认另有上一版记录。[有序加歌回归](../.trellis/tasks/11-30-ami-agent-capabilities/verification.md#2026-12-01-指定加歌顺序回归) · [网易云初验](../.trellis/tasks/archive/2026-12/11-30-ami-netease-playlists/verification.md)

安装包为 `artifacts/AMI-Android-0.5.9-test-67.apk`，SHA-256 为 `cb57119e2728273e7e3ba5792d1ab8dc7307e9cff9b97655c20e0b549009180b`。签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。专用模拟器从上一助手测试版覆盖安装后保留首次安装时间，已打开 QQ 音乐 Skills 密钥设置。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
