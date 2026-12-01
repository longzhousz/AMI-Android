# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线。助手测试版 **0.5.8-test / 66** 使用 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，可与原版并存。

## 当前方向

AMI 的应用内助手支持查歌与选曲、播放与队列控制、按来源设置红心、网易云曲库与发现、离线歌单和网易云自建歌单。指定加歌顺序时，助手在添加后自动读回，按需重排并再次核对。可以从本周聆听记录预览歌单草稿，确认后写入，取消或部分失败后核对余下项目。歌词翻译、统计、授权重扫与缓存沿用原生持有者。登录、备份恢复、文件夹授权与安装更新由原生界面接续。外部 Agent 仍通过 SAF Bridge 交换文件，旧动作沿用原格式。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [Agent Bridge](AGENT_BRIDGE.md)

## 验证范围

`0.5.8-test` 的 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 已通过。JVM 通过 228 项，API 36 专用模拟器通过 13 项助手对话、本地歌单和曲库迁移用例。上版的 Media3、SAF 和权限回归及 Kotlin 优化夹具回放另有记录。[验收记录](../.trellis/tasks/11-30-ami-agent-capabilities/verification.md) · [能力覆盖表](../.trellis/tasks/11-30-ami-agent-capabilities/coverage.md)

2026-12-01 在独立 API 36 模拟器上使用专用账号和真实 DeepSeek 对话验收网易云歌单。0.5.8-test 按第 2 首、第 1 首加入临时歌单，原生核对回执与独立远端读回一致，临时歌单已清理。建单、改名、加减歌曲、显式重排与删除确认另有上一版记录。QQ 音乐仍待正式目录和播放授权，目前在合成优化夹具中登记。[有序加歌回归](../.trellis/tasks/11-30-ami-agent-capabilities/verification.md#2026-12-01-指定加歌顺序回归) · [网易云初验](../.trellis/tasks/archive/2026-12/11-30-ami-netease-playlists/verification.md)

安装包为 `artifacts/AMI-Android-0.5.8-test-66.apk`，SHA-256 为 `1ba5c5c385cbfeda31fa0c3c2e5f53ac209d74341c41df6f8879428540a00eb7`。签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`，与上一助手测试版一致。专用模拟器覆盖安装后保留首次安装时间，并可打开助手面板。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
