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

## 保存可靠性复验 · 2026-11-26

- 本机交付 `AMI Test`，包名 `com.longzhousz.ami.assistanttest`，版本 `0.5.0-test / 58`。本地 APK 为 `artifacts/AMI-Android-0.5.0-test-58.apk`，SHA-256 为 `5463c2137afd602cb64a60148aaf333c7862f9f0949f0f9ce39ad42e6ed6e222`。检查签名后在模拟器和 vivo V2509A（API 37）覆盖更新独立测试包。手机上 MusicPreview 0.4.4 的版本、初装和更新时间一致。
- 最终 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 通过。JVM 185 项、API 36 模拟器定向回归 35 项通过。新增回归模拟模型漏调用、断网和写入失败，验证重开助手仍读取提交状态和成功回执。切回默认、再打开已保存体验，以及普通曲库里取消预览后重新定制均通过。
- 独立包版本代码 57 使用真实 DeepSeek 验证「就这样吧」与「以后都用这个布局」，两轮都收到保存回执。模拟器关闭网络后，对话提示中断，原生「保存布局」仍成功落盘，冷启动读回唱片架。版本代码 58 复验「以后都用这个布局」并在断网冷启动后实际启动随机播放。在 320 dp 宽、1.5 倍字号和深色模式下，保存与默认体验入口可见，点按「取消预览」收到原生回执。
- 真机通过真实 DeepSeek 从默认体验预览本地专辑架，使用「保存布局」命名为 `Record Shelf`。专辑架切到已登录账号的网易云收藏并显示实际封面。手机本地收藏为空时，按钮明确提示，播放器保持原状态。更新版本代码 58 后，已保存唱片架仍能打开。临时收藏一首本地曲目后，点同一按钮使媒体会话由 `PAUSED` 进入 `PLAYING`，唱片架保持网易云来源。测试后移除临时收藏，确认恢复为空。
- 真机从默认播放页生成并保存 `Practice`。先后在两首无可用时间轴的本地歌曲点「Replay Line」，分别保持 37,880 ms 和 8,723 ms，应用显示缺少可跳转时间。之后从已登录账号的收藏专辑播放一首带时间轴的曲目，切回 `Practice` 点重听，实际从 9,055 ms 定位到 9,000 ms，保持暂停。冷启动后「我的体验」仍显示 `Practice` 和 `Record Shelf`。
- 真机熄屏先进入 `Dozing`，随后进入 `Asleep`。媒体会话在熄屏时仍处于 `PLAYING`，切回暂停后核对播放位置累计推进 7,785 ms。
- 检查及设备证据记录于 `artifacts/ai-experience-qa/save-authority-gradle.log`、`save-authority-android.log`、`save-refinement-first-approval.txt`、`save-refinement-second-approval.txt`、`save-refinement-offline-*`、`save-refinement-phone-shelf.txt` 和 `save-authority-phone-*`。手机记录只保留测试动作、固定界面状态与媒体会话状态。

## 整页组件化 · 2026-11-27

| 用例 | 本版验证 |
| --- | --- |
| A8 · 共用工具栏 | 登录夹具在浅色、深色下实测搜索、指南针和 AI 的触控框为 48 dp，间距为 8 dp，图标中线对齐，末端安全边距为 16 dp。截图核对单层玻璃。曲库与播放页的自定义快捷按钮使用同一组件，原有动作测试通过。 |
| A9 · 来源和搜索 | Android 复验分别隐藏和恢复本地、网易云。使用登录夹具核对网易云会话标识保持一致，另用 JVM 注册第三来源后核对独立显隐。验证搜索收起、指南针移除和自定义本地专辑退场。 |
| A10 · 入口与清空 | Android 回归覆盖无模型密钥的操作、播放不断、从只有 AI 的布局重新加入导航，并从「我的体验」取回默认。独立包用飞行模式和关闭 Wi-Fi 复验，冷启动继续显示左下角自定义图标和文案。 |
| A11 · 迁移和回执 | JVM 覆盖 v1 组件标识、布局顺序、绑定和选中体验，验证新格式保存后能读回显式空布局。专用模拟器从测试版 58 同签名更新到 59，先前的「唱片架」「练歌」均能读回，原版安装信息一致。最终独立包使用真实 `deepseek-flash` 预览隐藏本地并移动 AI 到左下角，核对原生回执和实际界面，再取消预览恢复默认。 |

- 完整 Gradle 检查通过。JVM 192 项和专用 API 36 模拟器 51 项定向用例通过。证据为 `artifacts/ai-experience-qa/ui-modularity-final-gates.log` 和 `ui-modularity-instrument.log`。
- 工具栏浅、深色截图见 `artifacts/ai-experience-qa/ui-modularity-toolbar-light.png` 和 `ui-modularity-toolbar-dark.png`。最终独立包在 320 dp、1.5 倍字号和深色主题下完成离线恢复默认。设备及持久化证据见 `artifacts/ai-experience-qa/ui-modularity-v5*`、`ui-modularity-final-*` 和 `ui-modularity-only-ai.png`。
- 独立包 `artifacts/AMI-Android-0.5.1-test-59.apk` 的包名为 `com.longzhousz.ami.assistanttest`，安装名为 **AMI Test**。APK SHA-256 为 `7b5a34774922795d08e948553232e59774478e642be02c5c4f9e8884faac5771`，开发签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。
- 本版真机、真实网易云账号、TalkBack、横屏及 2 倍字号留待复验。第三来源用例覆盖目录、布局和存储契约。来源切换栏沿用默认排列，体验当前可独立控制各来源的显隐。

## 助手面板与固定入口 · 2026-11-27

- 默认入口以应用安全区为参照，距顶部 **12 dp**、距末端 **16 dp**。优化测试包用 UI 树逐页核对曲库、我喜欢、专辑详情、播放和设置的触控框坐标一致。使用 **300 dp** 登录夹具验证搜索和指南针换行时入口保持原位。
- 应用外壳统一处理用户选择的位置。旧的 `toolbar` 位置表示顶部居中，底部锚点在切页后也保持相同的安全区偏移。原生手动编辑和对话工具可使用五种位置，切页继续使用同一会话。
- 两个面板外按钮共用 `ActionIcon`，检查 **48 dp** 触控框、按钮间距和距面板各 **8 dp**，以及 **16 dp** 的右边距。面板里的页面说明与空态提示已移除，页面上下文和长按目标随请求保留。面板可从空白外侧或关闭键收起，可逐层返回。
- 最终构建通过 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest`。JVM 通过 **192** 项。扩展 Android 回归在候选构建通过 **91/92** 项，余下一条旧断言把曲库首排与工具栏的留白计为失败。最终断言核对刷新前后首排的坐标，并验证首排位于工具栏下方。最终构建的助手、工具栏和刷新定向复验共 **9** 项，全部通过。对应日志为 `assistant-anchor-verified-gates.log`、`assistant-anchor-delivery-android.log` 和 `assistant-anchor-final-focused.log`。
- 独立包为 `artifacts/AMI-Android-0.5.4-test-62.apk`（`com.longzhousz.ami.assistanttest`，**AMI Test**，最低 Android 13）。SHA-256 为 `95d85310796516c65c29e61b33e8c87830bdfd20921d6ef8aeb5a316efce335c`，证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。测试安装沿用版本代码 59 的初装时间，保留「唱片架」和「练歌」。原版 MusicPreview 的版本、初装和更新时间核对一致。
- 同一独立包在约 **274 dp** 宽、**1.5 倍**字号和深色主题下打开并关闭助手。于 **320 dp** 宽、**2.0 倍**字号预览移动到顶部居中，曲库与设置的坐标一致。横屏在有待保存草稿时弹出实际键盘，截图确认输入文字完整可见，发送按钮可达。测试在 API 36 专用模拟器进行，真机玻璃观感和 TalkBack 待验。截图与 UI 树位于 `artifacts/ai-experience-qa/assistant-anchor-v62-*`。
