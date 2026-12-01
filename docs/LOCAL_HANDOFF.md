# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线。助手测试版 **0.5.7-test / 65** 使用 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，可与原版并存。

## 当前方向

AMI 的应用内助手支持查歌与选曲、播放与队列控制、按来源设置红心、网易云曲库与发现、离线歌单和网易云自建歌单。可以从本周聆听记录预览歌单草稿，确认后写入，取消或部分失败后核对余下项目。歌词翻译、统计、授权重扫与缓存沿用原生持有者。登录、备份恢复、文件夹授权与安装更新由原生界面接续。外部 Agent 仍通过 SAF Bridge 交换文件，旧动作沿用原格式。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [Agent Bridge](AGENT_BRIDGE.md)

## 验证范围

`spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 已通过。JVM 通过 217 项。专用 API 36 模拟器通过 51 项定向回归，核对 Media3 播放、旧库迁移、备份、实际 SAF 文件交换和权限撤销。Kotlin 优化夹具的 16 项离线回放通过。[本轮验收](../.trellis/tasks/11-30-ami-agent-capabilities/verification.md) · [能力覆盖表](../.trellis/tasks/11-30-ami-agent-capabilities/coverage.md)

2026-12-01 在独立 API 36 模拟器上使用专用账号和真实 DeepSeek 对话验收网易云歌单。已核对建单、改名、加减歌曲、重排、删除确认与远端清理。QQ 音乐仍待正式目录和播放授权，目前在合成优化夹具中登记。[网易云实测记录](../.trellis/tasks/archive/2026-12/11-30-ami-netease-playlists/verification.md)

安装包为 `artifacts/AMI-Android-0.5.7-test-65.apk`，SHA-256 为 `80d605d61e6b2299430661c44a298790912a637cf09db82f5939da32196752d3`。签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`，与上一助手测试版一致。专用模拟器覆盖安装后保留首次安装时间，并可打开助手面板。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
