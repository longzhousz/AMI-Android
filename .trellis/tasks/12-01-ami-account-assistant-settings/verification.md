# 账号与 AMI 助手设置验收

## 2026-12-01 · 0.5.10-test

- 仓库 Wrapper 的 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest` 均通过。JVM 共 235 项，无跳过。
- 在干净 API 36 QA 模拟器上共通过 9 项仪器测试。覆盖曲库登录快捷入口、两家音乐服务的账号页、AI 配置迁移、无密钥时重复跳转、助手默认关闭、启用与关闭、仅保留助手的体验恢复、更新与授权快捷导航以及系统工具回执。浅色、深色和 1.5 倍字体用于界面检查。
- 首轮回归发现从恢复设置重新开启助手后，设置会挡住用户加回的曲库导航，已修正并通过回归。旧夹具的空曲库用例因已有数据超时，同一用例在新建模拟器通过。
- 在原 API 36 测试模拟器以相同包名和证书从 0.5.9-test / 67 覆盖安装，首次安装时间保持一致。升级后网易云账号显示已登录，QQ 音乐个人 Skills Key 和 DeepSeek API Key 都显示已加密保存，助手按钮初始隐藏。
- 在覆盖安装后的优化包中开启助手并冷启动，按钮保持可见。关闭后再次冷启动，设置保持关闭且按钮隐藏。验收结束时助手开关处于关闭状态。
- 独立测试包为 `artifacts/AMI-Android-0.5.10-test-68.apk`，包名 `com.longzhousz.ami.assistanttest`，大小 6,367,942 字节，SHA-256 为 `845fe953afe19868307afa40a8f59a575f4f4cb78365c90ad7b6ca67fbd8c774`。证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。

本次通过模拟器验证设置、入口与本机偏好。QQ 音乐查询和网页起播见[接入验收](../../../11-30-ami-qq-music-provider/verification.md)。
