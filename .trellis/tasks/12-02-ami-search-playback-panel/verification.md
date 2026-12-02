# AssistantTest 73 集成验收

2026-12-02，专用模拟器 `ami-ai-native-qa`，Android 16 / API 36，`emulator-5580`。集成提交 `1a81822` 包含面板提交 `aa555e2`，本轮授权回归和验收读数改动在 `f6cad97`。文中的 `ami73-qa/` 指本地布局工作树的 [本轮证据](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/)，面板的 [独立报告](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-panel/artifacts/panel-qa/README.md) 保存了原始画面与采样表。归档后，这两个目录仍位于主仓 `artifacts/ami73-library/artifacts/ami73-qa/` 和 `artifacts/ami73-panel/artifacts/panel-qa/`。

## 行为与读回

| 编号 | 操作及实际读回 |
| --- | --- |
| 1 | 已登录的合成网易云曲库中，默认放大镜/叉的触控边界为像素 `[618,168][744,294]`，指南针为 `[765,168][891,294]`。交换两者顺序后边界互换。两种布局都在原搜索按钮中心连续做了两轮“打开 → 取消”，每次展开时指南针仍可见且边界相同。另测 300 dp 宽度的换行和助手避让、原生顶部来源与视图行换位、显式网络检索及返回。整项顶栏用例在系统 200% 字号下复跑通过。交付 R8 上本地搜索/叉的触控框为 [912,168][1038,294]，从同一点 (975,231) 连做两轮均保持该边界。 |
| 2 | 点击居中握柄可收起，再从原入口打开。Debug 还覆盖慢拖回弹、快速下滑、中途反向、键盘优先返回、管理子页返回和 Android 无障碍收起动作。面板报告测得触控框 80 × 48 dp，横条 32 × 6 dp，距面板顶 8 dp。交付 R8 上，1080 px 屏幕中握柄触控框为 [435,820][645,946]，中心 x=540。通过可见按钮打开“我的体验”、读取默认体验、返回对话并用握柄收起。 |
| 3 | 合成网易云目录中，`乐团 102 晴夜` 跨艺人与歌名命中个人歌单的《晴夜列车》，`海湾` 命中《红心海湾》，`midnihgt` 命中收藏专辑 Midnight Atlas，进入专辑可读到收藏专辑曲目。这三次查找的全站关键词请求累计始终为 0。随后只有网络中的歌曲与专辑各触发 1 次，对应网易云类型 1、10。这组操作在进入公共专辑详情前共读个人目录列表 9 次。个人专辑页的空查询可携“遥远唱片”进入显式全站查找，读详情再返回时原查询仍在。91 首歌的夹具在后续页失败时保留首屏命中、标记不完整，未读范围内没有已知命中时返回失败，全站请求均为 0。JVM 另查跨字段、全半角、漏字、错字与相邻字母对调。 |
| 4 | 命名体验长按、取消、删除其他条目或删除当前条目与回退默认体验均有设备覆盖。默认项没有删除动作。面板独立冷启动证据中，取消前后存储文档相同。确认后旧 PID 27717 退出，新 PID 30311 读取默认体验与保留条目 QA73Keep，已删除条目没有重现。 |
| 5 | 历史滚动后标题收起，回顶恢复。列表测量竖屏从 396.57 增至 443.43 dp，横屏 200% 字号从 131.43 增至 197.33 dp。新消息、输入焦点、草稿、关闭再打开及回顶由面板定向用例覆盖。 |
| 6 | 当前轮回复直接展开，语义树没有“收起助手说明”。下一轮及重开的历史说明可逐条展开，结果卡、回执与确认仍可读。长回复横屏大字号回归覆盖发送后跟随实际新增轮次。 |
| 7 | 沿用面板窗口对相同界面代码的 24 张模拟器原始 PNG 和 648 对像素采样。设置、播放器分别测系统深浅模式下的常态、按下和写盘状态。73 候选中所有采样文字与勾选最低均为 8.03∶1。旧版写盘态部分按钮约为 2.07–2.82∶1。[采样表](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-panel/artifacts/panel-qa/pixels.csv) |
| 8 | Debug 中北岸、南岸有同名可解码音轨。搜索仅列出两个候选。不指明艺人的点歌要求选择。外站页面、不可用版本、零命中分别返回对应状态。这些操作始终保留原曲暂停队列。明确“播放北岸的《晴夜列车》”在同轮提交后，Media3 读回 `experience-test-1`，`playing=true`，位置 124 ms，队列仅有该曲。接着“播放夜的第七章”和“播放北岸的晴夜列车”依次切换至 `experience-test-0`、`experience-test-1`，三次明确命名播放的模型调用增量为 0。交付 R8 中从界面发送 `play Lantern73`，Android 媒体会话返回正确曲名及 PLAYING，全屏播放器从 0:17 走到 0:21。旧数字选曲、单一来源完整队列、混合来源选中后只提交该来源、账号/批次失效与 SAF Bridge 也已覆盖。 |

## 质量门与修复

默认 Kotlin 助手运行时，Gradle Wrapper 使用 JDK 21，`--offline --max-workers=2 --no-parallel`。最终运行的 `spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleAssistantTest` 全部成功。JUnit XML 合计 300 项，失败、错误、跳过均为 0。Lint 为 0 错误、92 警告。普通 AssistantTest 使用 R8 与资源缩减，`ASSISTANT_HARNESS_FIXTURE=false`。

首次 detekt 报本地曲库首页复杂度 21，抽出空结果网络查找按钮，并让测量包含该按钮。首次定向仪器 15 项中有 1 项失败：扫描中撤销目录 B 的权限使仍可读的目录 A 一并无法发布。现按文件夹重新核对授权，再构成歌曲或专辑候选，批次发布及提交仍检查当前授权。复跑 15/15，0 失败、0 跳过。日志依次为 `quality-1.log`、`quality-2.log`、`target-1.log`、`quality-3.log`、`target-2.log` 和 `target-metrics.txt`。

默认 Debug 仪器套件使用 `com.longzhousz.ami.test/com.longzhousz.ami.RecoverySeedInstrumentation`，未加类名、阶段或过滤参数。结果 352/352，用时 604.435 秒，0 失败、0 跳过。定向 15 项用时 46.184 秒。额外的 200% 字号顶栏复跑 1/1，用时 9.987 秒。以上复跑均单独计数。面板原分支还单独完成 42 项定向、横屏 200% 三项、TalkBack 一项。像素及删除冷启动引用该窗口证据，冷启动记录早于最后的长回复跟随修复。参见 [最终质量门](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/quality-3.log)、[仪器汇总](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/suite-summary.json)、[完整原始输出](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/full-1.log)、[定向读数](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/target-metrics.txt)。

## 同签覆盖与交付包

| 身份 | 结果 |
| --- | --- |
| 包名、候选版本 | `com.longzhousz.ami.assistanttest`，`0.5.15-test` / 73 |
| 唯一交付 APK | [/Users/loong/Documents/AMI-Android-git/artifacts/AMI-Android-0.5.15-test-73.apk](/Users/loong/Documents/AMI-Android-git/artifacts/AMI-Android-0.5.15-test-73.apk)，6,626,754 字节 |
| 72 基线文件与设备回拉 SHA-256 | `e69aa0be23bb17d0e367691c9ff4457114b1ac0767c4f2d096b929ceb71f1a0b` |
| 73 交付文件与设备回拉 SHA-256 | `0870dcf7533651da62d84818a3b5b78f476249fbbd2c9bac0d7e360a81262b93` |
| 72、73 的签名证书 SHA-256 | `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39` |
| 用户 0 的升级前后首次安装时间 | 均为 `2026-11-26 09:28:45`。设备上保留原 72 安装，直接执行 `adb -s emulator-5580 install -r` 返回 Success，两次回拉的 base.apk 分别与对应宿主文件逐字节相等。 |

[升级前身份](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/upgrade-before.json)和[升级后身份](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/upgrade-after.json)记录了证书、包名、版本、字节数、摘要与首次安装时间。

## 优化包实际操作

在独立临时 Android 用户中打开同一交付包，从“导入本地音乐”进入系统文件选择器，通过“使用此文件夹”授予 AMI73Audio 的访问权。夹具为 16 kHz、单声道、100 秒的可解码 PCM WAV。曲库歌曲视图显示 Lantern73。经设置界面启用助手，输入纯合成 Key 后从可见输入框发送 `play Lantern73`。结果卡显示“本地曲库”和“1. Lantern73”。

发送后，从 Android 媒体会话读到包名 `com.longzhousz.ami.assistanttest`、曲名 Lantern73 和 `PLAYING(3)`。随后从设置页迷你播放器的曲名进入全屏播放器，两次读取可见进度为 0:17 和 0:21，总长均为 1:40。此次点歌没有手选歌曲或再回复序号。[系统会话与播放器读数](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/r8-named-player.json) · [原生助手回执](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/r8-named-receipt.png) · [播放器原屏](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/r8-named-player-second.png) · [握柄测量](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/r8-panel.json)。

收尾已移除本次临时用户及其合成 Key、媒体和文件夹授权。当前只有原用户 0，1080 × 2400、420 dpi、字号 1.0、浅色、自动旋转，原输入法已恢复，TalkBack 与触摸探索均关闭。检查时媒体会话栈为空。网易云、QQ 音乐、外站和普通模型查询的验证使用受控夹具。真实账号、在线模型、实体设备听感及功耗未测。[归还状态](/Users/loong/Documents/AMI-Android-git/artifacts/ami73-library/artifacts/ami73-qa/restored-device.json)
