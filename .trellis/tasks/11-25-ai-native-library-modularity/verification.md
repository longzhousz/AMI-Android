# AMI 助手实施与验证

实现分支为 `codex/ai-native-library-modularity`，以 `origin/main@d421174` 的 0.4.4 应用为基线。构建使用 JDK 21 和仓库 Wrapper。Android 验证在专用 API 36 模拟器进行。真实 DeepSeek 使用 `deepseek-flash`，曲库使用三首经系统文件夹授权导入的合成音频，其中两首带时间轴。网易云登录后流程使用回包夹具。

## 验收记录

| 用例 | 已验证的范围 | 余下验收 |
| --- | --- | --- |
| A1 | Android 模型夹具在曲库、专辑详情、播放和设置打开同一会话。真实 DeepSeek 把「刚才加的按钮」移动到歌词上方，也根据长按选中的「随机播红心」把它移动到唱片架上方。通过实际组件位置核对顺序，换回默认体验时原队列继续播放。 | 真机与 TalkBack 验证。 |
| A2 | 在 `0.5.0-test / 55` 通过真实模型生成并保存「唱片架」和「练歌」。首次说保存「练歌」时，模型文字称已保存，应用显示本轮未执行并保留预览。明确重试后收到原生保存回执。飞行模式且关闭 Wi-Fi 后结束进程，冷启动仍选中「练歌」，两份体验可切换，安装信息一致。 | 继续观察自然语言保存的一次成功率。 |
| A3 | 实体按钮将合成歌曲从 12,212 ms 跳到第三句 9,800 ms，断网重启后按钮仍可用。初轮即时跳转的文字把保持暂停说成重新播放。最终包发送播放状态回执后，真实模型说明播放器仍暂停，媒体会话确认从 6,026 ms 定位到第二句 4,500 ms。Android 回归覆盖另一首带时间轴的歌曲、过期歌曲和无时间轴时的位置保护。 | 真机及更多歌词样本。 |
| A4 | 真实模型尝试切换为网易云收藏，在未登录时得到原生登录提示，保留本地唱片架。网易云回包夹具覆盖已登录时的展示来源、收藏详情和账号隔离。随机按钮在断网时提交播放队列并进入播放状态。空收藏用例保持原队列。 | 真实网易云账号下的整个切换与播放流程。 |
| A5 | 最终独立包用真实模型取消新增时长的预览，原生界面恢复已保存的「练歌」。JVM 覆盖撤销、重复工具调用、未知动作、取消和中断后的回执。Android 验证离开播放页后旧访问轮次的编辑返回 `stale_page`。 | 真实服务中断后的行为。 |
| A6 | Debug 的模型夹具查询目录并添加新登记的「曲目时长」。最终独立包中，真实模型按「把这首歌一共多长显示在封面下面」新增时长，原生界面显示 `曲目时长 0:18`。另一次真实调用询问 QQ 音乐，助手说明未接入，应用保持现状。 | — |
| A7 | 首轮以 Debug 和 MusicPreview 完成 0.4.4 同签名覆盖启动。升级前后 Debug 的夹具收藏、手排曲序、手动歌词、译文及听歌统计逐项相同。外部 Bridge 取消、权限、确认分类及账号队列纳入回归。 | 真机覆盖升级。 |

## 证据位置

- 首轮 Gradle 和 Android 回归见 `artifacts/ai-experience-qa/gradle-verified.log`、`instrument-verified.log`，当时通过 172 项 JVM、34 项 Android 定向用例。外部 Bridge 的请求取消另外独立复测三次。
- 0.4.4 同签名升级用的 MusicPreview 为 `com.longzhousz.ami.musicpreview`，版本 `0.4.4 / 52`，APK SHA-256 为 `364920d3b1e1846208973625e0a6b6378f77c30d2454eb12963163294b6fb805`。升级前后夹具数据见 `artifacts/ai-experience-qa/upgrade-before.txt`、`upgrade-after.txt`。
- 独立版的真实对话、布局和媒体位置见 `artifacts/ai-experience-qa/r2-shelf-*`、`r2-practice-*`。冷启动、断网动作和安装信息见 `r2-offline-*`。
- 交付包由 `assembleAssistantTest` 构建，包名 `com.longzhousz.ami.assistanttest`，安装名 **AMI Test**，版本 `0.5.0-test / 56`。本地 APK 为 `artifacts/AMI-Android-0.5.0-test-56.apk`，SHA-256 为 `3bbf07f05421da3ac3db310e8862053e72ee06a37fa380a9570a9372c614e356`，开发签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。从版本代码 55 同签名更新成功，原版 MusicPreview 的版本、初装和更新时间一致。
- 最终 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 通过。JVM 179 项、Android 定向回归 34 项通过。Gradle 和 Android 日志见 `artifacts/ai-experience-qa/assistant-test-final-checks.log`、`assistant-test-final-instrument.log`。
- 最终包的即时跳转、界面时长和取消预览见 `artifacts/ai-experience-qa/assistant-test-final-seek-*`、`assistant-test-final-duration-*` 和 `assistant-test-final-cancel-preview.txt`。
