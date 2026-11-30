# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线。助手测试版 **0.5.5-test / 63** 使用 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，可与原版并存。

## 当前方向

AMI 正在从本地播放器转为 agent-native。应用内对话可以查网易云并展示原生候选，在随后一轮按明确序号提交播放。查歌保留当前队列。原生「编辑布局」和模型使用同一份体验，在断网时可以隐藏来源、增减可选控件和恢复默认。AI 按所选位置固定在各页的同一处，窄屏由其他控件换行。外部 Agent 继续通过交换文件夹接入，与助手复用网易云查询和播放准备。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [界面设计规范](UI_DESIGN.md) · [Agent Bridge](AGENT_BRIDGE.md)

## 验证范围

`spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 通过。JVM 通过 196 项，专用 API 36 模拟器通过 23 项定向回归，覆盖有序候选、权限与账号隔离、原生播放、取消及原有布局。跨页固定入口与玻璃效果的前一版验证见 [助手界面验证](../.trellis/tasks/11-25-ai-native-library-modularity/verification.md)。

Kotlin 与 ADK 各通过 14 项离线场景及两轮共 6 项 DeepSeek 场景。交付包使用 Kotlin，ADK 保留为可选实验。查歌、授权与音源由合成夹具提供。[助手 Harness 验收](../.trellis/tasks/archive/2026-11/11-27-ami-assistant-harness/verification.md)

安装包为 `artifacts/AMI-Android-0.5.5-test-63.apk`，SHA-256 为 `7cc38a29852a1e1196f82af1aafe5f85466e5eec4b40e4952341ffab2e963714`。测试包签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
