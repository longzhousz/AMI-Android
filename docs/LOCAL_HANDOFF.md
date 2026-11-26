# AMI 当前交接

当前发布 **0.4.4 / versionCode 52**（`com.longzhousz.ami.musicpreview`，最低 Android 13）。开发分支 `codex/ai-native-library-modularity` 以 `origin/main@d421174` 为基线；助手测试版 **0.5.0-test / 58**（`com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，本机开发签名，可与原版并存）。

## 当前方向

AMI 正在从本地播放器转为 agent-native。应用内对话窗口用真实模型理解意图，发现并操作已声明的音乐组件，把布局与动作保存为命名体验。本地曲库、网易云、播放页、歌词翻译、统计和备份继续保留。界面组件化的目标是所有来源都可独立隐藏，AI 入口保持可达且可以移动。外部 Agent 继续通过交换文件夹接入。[使用说明](USER_GUIDE.md#ami-助手与我的体验) · [界面设计规范](UI_DESIGN.md) · [Agent Bridge](AGENT_BRIDGE.md)

## 验证范围

最终 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest`、`assembleAssistantTest` 通过；JVM 185 项、API 36 模拟器定向回归 35 项通过。真机 vivo V2509A（API 37）覆盖保存、断网冷启动、熄屏播放与媒体会话；真实 DeepSeek 使用 `deepseek-flash`。真机 TalkBack、真实网易云账号完整切换和真实服务中断仍未覆盖，模拟器不替代真机听感、帧率、耗电和原子岛证据。详细验收表与证据位置见 [助手实施与验证](../.trellis/tasks/11-25-ai-native-library-modularity/verification.md)。

安装包为 `artifacts/AMI-Android-0.5.0-test-58.apk`，SHA-256 为 `5463c2137afd602cb64a60148aaf333c7862f9f0949f0f9ce39ad42e6ed6e222`。发布证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。

0.4.4 的发布说明、行为清单与验证数字保留在 [0.4.4 归档](archive/LOCAL_HANDOFF_0.4.4.md)；更早记录见 Git 历史。构建、真机与测试边界见 [本地开发](LOCAL_DEVELOPMENT.md)。
