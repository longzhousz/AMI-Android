# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线。助手测试版 **0.5.6-test / 64** 使用 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，可与原版并存。

## 当前方向

AMI 正在从本地播放器转为 agent-native。应用内助手可以查询网易云和已授权的本地曲库，展示原生候选，并在随后一轮按明确序号提交播放。查歌保留当前队列。外部 Agent 继续通过交换文件夹接入，与助手通过同一 Harness 调用网易云查询和原生播放。原生「编辑布局」和模型使用同一份体验，在断网时可以隐藏来源、增减可选控件和恢复默认。AI 按所选位置固定在各页的同一处，窄屏由其他控件换行。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [界面设计规范](UI_DESIGN.md) · [Agent Bridge](AGENT_BRIDGE.md)

## 验证范围

`spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 通过。JVM 通过 208 项，专用 API 36 模拟器通过 29 项定向回归，覆盖实际 SAF 文件交换、授权撤销、有序候选、账号隔离、原生播放、取消及布局。跨页固定入口与玻璃效果见 [助手界面验证](../.trellis/tasks/11-25-ai-native-library-modularity/verification.md)。

交付包继续使用 Kotlin。QQ 音乐查询通过合成目录验证，歌单写入通过内存夹具验证。原生查询、授权及音频使用合成数据，真实模型与离线回放分开记录。[本轮 Harness 验收](../.trellis/tasks/archive/2026-11/11-30-ami-harness-kernel/verification.md) · [上一轮 Kotlin／ADK 对照](../.trellis/tasks/archive/2026-11/11-27-ami-assistant-harness/verification.md)

安装包为 `artifacts/AMI-Android-0.5.6-test-64.apk`，SHA-256 为 `f4c6f34ea27c68ff57027d2ddbb856349e742c4643c039e1ca27bc25dc77113b`。测试包签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
