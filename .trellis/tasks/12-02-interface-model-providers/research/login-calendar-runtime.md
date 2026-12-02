# 登录与年历的前后验证

使用 0.6.0 的同源 Debug 基线与独立、只读启动的 API 36 模拟器 emulator-5592。测试安装使用合成曲目、合成聆听统计及 ami.invalid 的测试表单和 Cookie。没有登录真实账号。

| 路径 | 原版观察 | 修复后观察 |
| --- | --- | --- |
| 网易云登录窗旋转 | 横屏重建了持有合成表单的 WebView，旧节点断言失败 | 窗口随系统调整大小。合成输入和会话连续，结束此登录后合成 Cookie 消失。 |
| 我的聆听 → 年 → 12 月 | 点月份不会打开每日明细。每个日期只能命中缩略图内一小格 | 可点击整个月份，按至少 48dp 高的行选日。真实触点选中 12 月 31 日后，返回年历并显示当天的统计状态。 |

合成登录与报表类首轮 6/6。最终竖屏复跑 2/2，2400×1080 横屏、200% 字号下选日复跑 1/1。截图中横屏可见月名、每日状态和关闭操作。隔离构建的 lintDebug、detekt 与 Debug 构建均通过。原始结果位于本机 `artifacts/interface-model-providers/continuity/`，分别为 `before-test.log`、`fixed-test.log`、`chartU5.log`、`chartU5Land.log`、`chartU5Land-environment.json` 与 `chartU5Land-december-days.png`。

## 播放器缩短窗口

将原竖屏套件直接运行于横屏 200% 字号，结果 7/13；其中 6 个断言依赖控件初始可见、固定行数，或尝试点按滚出视口的控件。该轮单列，不计作整体通过。

另以合成音乐触摸验证播放器的纵向滚动。右栏滑动后出现歌词与翻译操作，真实触点成功切换到歌词，随后触发网易云译文回调，测试 1/1。证据位于同目录 `player-probe.log`、`player-initial.png`、`player-after-scroll.png` 和 `player-lyrics.png`。未使用在线音乐服务。本轮没有复现播放页实际控制不可达。

## 主仓集成包复验

在同一模拟器上安装主仓 0.6.1（55）Debug 与配套仪器 APK，完整重跑 TranslationModelCatalogTest（9）、TranslationClientTest（5）、PersonalDataBackupTest（9），以及登录旋转与年历选日两项，25/25 通过。目录、密钥与翻译服务采用合成夹具。日志为同目录的 `provider-final.log`，被测文件摘要位于 `provider-verified-apks.sha256`。
