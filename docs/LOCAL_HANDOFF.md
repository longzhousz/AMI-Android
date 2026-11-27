# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线。助手测试版 **0.5.3-test / 61** 使用 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，可与原版并存。

## 当前方向

AMI 正在从本地播放器转为 agent-native。应用内对话可以发现和编辑原生音乐组件。原生「编辑布局」和模型使用同一份体验，在断网时可以隐藏来源、增减可选控件和恢复默认。从默认右上角可把 AI 移到另一侧、底部安全区或工具栏内，调整图标与文案，并保存为命名体验。外部 Agent 继续通过交换文件夹接入。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [界面设计规范](UI_DESIGN.md) · [Agent Bridge](AGENT_BRIDGE.md)

## 验证范围

`spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 通过。JVM 通过 192 项，专用 API 36 模拟器此前通过 51 项定向回归；本轮另跑 6 项助手流程回归和 1 项工具栏布局回归，全部通过。新版覆盖本地与网易云显隐、登录夹具下的顶栏对齐、来源退场、播放连续性及旧体验升级。真机、TalkBack 和真实网易云账号留待本版复验。真机保存及锁屏播放证据来自 `0.5.0-test / 58`。详细结果与证据位置见 [助手实施与验证](../.trellis/tasks/11-25-ai-native-library-modularity/verification.md)。

安装包为 `artifacts/AMI-Android-0.5.3-test-61.apk`，SHA-256 为 `03125c46ad7ed7c4f360a3173b7bf69529b92ccaf5551ceff512cef098eb3202`。测试包签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
