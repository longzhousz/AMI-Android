# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线。助手测试版 **0.5.4-test / 62** 使用 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，可与原版并存。

## 当前方向

AMI 正在从本地播放器转为 agent-native。应用内对话可以发现和编辑原生音乐组件。原生「编辑布局」和模型使用同一份体验，在断网时可以隐藏来源、增减可选控件和恢复默认。AI 按所选位置固定在各页的同一处，窄屏由其他控件换行。助手面板的操作键在面板上方。外部 Agent 继续通过交换文件夹接入。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [界面设计规范](UI_DESIGN.md) · [Agent Bridge](AGENT_BRIDGE.md)

## 验证范围

`spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 通过。JVM 通过 192 项，专用 API 36 模拟器最终通过 9 项助手与曲库定向用例。独立包核对了跨页坐标、窄屏深色、两倍字号和横屏键盘。更新已有测试安装后，「唱片架」和「练歌」可读回，原版安装信息一致。真机玻璃观感和 TalkBack 留待本版复验。详细结果与证据位置见 [助手实施与验证](../.trellis/tasks/11-25-ai-native-library-modularity/verification.md)。

安装包为 `artifacts/AMI-Android-0.5.4-test-62.apk`，SHA-256 为 `95d85310796516c65c29e61b33e8c87830bdfd20921d6ef8aeb5a316efce335c`。测试包签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
