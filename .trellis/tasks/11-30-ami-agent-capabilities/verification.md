# AMI Agent 能力集成验收

## 本轮实现

- 助手接入播放控制、Media3 队列、按来源设置红心、网易云个人曲库和发现音乐。旧 Bridge 动作保持请求和结果字段，播放器状态返回真实队列位置。
- 本地离线歌单支持原生界面、助手和 Bridge，含 SQLite v6 原地升级、备份 v1/v2 兼容及选定版本起播。网易云自建歌单接入同一对象契约，从当前账号写入后读回。
- 删除由用户确认。验证令牌轮换、账号／权限变化、交换目录写权限撤销、读取后的引用失效，以及桥接请求落盘前后的一次结算。
- 本周组合草稿使用实际收听时长选择候选，待定版本需选择。取消停止余下步骤，重试核对后补齐失败项，最终读回并校正曲序。
- 当前歌词翻译、周报、重扫和缓存走原生持有者。导入和原生更新路径用合成模型调用经过 Compose 入口；登录、备份恢复由 Android 原生界面接续。

## 实际验证

- 仓库 Wrapper 执行 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest`、`assembleAssistantTest`，均通过。JVM 217 项通过。
- 最终调试构建的两批模拟器测试通过 47 和 5 项，其中一项歌词翻译重合，合计 51 个不同用例。测试包与调试安装分别核验。
- `0.5.7-test / 65` 的包名为 `com.longzhousz.ami.assistanttest`，最低 API 33。签名证书与 `0.5.6-test` 一致。专用设备从上一版覆盖安装，首次安装时间不变，最终无夹具 APK 可冷启动并打开助手输入框。常规 APK 的 DEX 未发现 QQ、Bridge 或助手仪器夹具入口标记。
- 安装包位于 `artifacts/AMI-Android-0.5.7-test-65.apk`，共 6,328,066 字节。SHA-256 为 `80d605d61e6b2299430661c44a298790912a637cf09db82f5939da32196752d3`。

## 证据边界

测试使用专用 API 36 ARM64 模拟器、JDK 21 与合成模型和音乐服务数据。优化夹具另用 Kotlin 运行时完成 16 个离线场景，其中包含 QQ 只读合成来源。实测 Media3 播放和 SAF 文件交换都在专用测试安装进行。

本轮没有用专用网易云账号做远端歌单写入、红心或连续私人 FM，没有跑真实 DeepSeek 本轮工具对话或真机测试。系统路由夹具不包含真实登录账号、选择私人备份或实际安装正式更新。QQ 生产目录和播放仍待取得接入授权。[QQ 授权核对](../11-30-ami-qq-music-provider/verification.md) · [网易云专用账号待验项](../11-30-ami-netease-playlists/verification.md)

[逐项能力覆盖](coverage.md)
