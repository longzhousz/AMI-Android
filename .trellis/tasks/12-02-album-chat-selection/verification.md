# 专辑选曲与助手界面验收

## 交付安装包

2026-12-02 在本地 `main` 构建原版 AMI 的 MusicPreview 优化包。应用名为 AMI，包名为 `com.longzhousz.ami.musicpreview`，最低支持 Android 13。

| 项目 | 核对结果 |
| --- | --- |
| 覆盖前版本 | GitHub 已发布的 0.4.4，versionCode 52 |
| 覆盖前 APK SHA-256 | `0f695ad54e7c0a0c0eac3155dfe68af1daa5755f27db60bca9b4440a9d5faeb2` |
| 交付版本 | 0.5.0，versionCode 53，6,614,130 字节 |
| 交付 APK SHA-256 | `3a7f210031cec12bb83cad5f8c187d240f6ea75975c56563ea3ed84822fd9a09` |
| 两版签名证书 SHA-256 | `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39` |

在 API 36 只读专用模拟器上安装 52。使用 Android 文件选择器授权包含两首合成 FLAC 的目录，并将 Maple 74 加入本地收藏。同签覆盖至 53 后，设备保留原首次安装时间，仍可访问授权目录，Maple 74 仍为已收藏。从设备读回的 APK 与交付文件逐字节一致。[覆盖前记录](../../../../../artifacts/album-chat-selection/r8/final/official-52.json) · [覆盖后记录](../../../../../artifacts/album-chat-selection/r8/final/official-53.json)

在交付包内开启助手，依次长按 Cedar 74、Maple 74，再次选择 Cedar 74。每次操作后仍停留在专辑。打开助手，附件中只出现两首歌。实际输入中文「把这些歌整理成歌单」并点发送后，助手显示核对回执。通过系统文件选择器导出的 AMI 备份中只有一张新歌单，两首成员依次为 Cedar 74、Maple 74，与选曲顺序一致。这条路径使用本地文件和原生歌单实现，无需配置 DeepSeek Key。[操作与读回](../../../../../artifacts/album-chat-selection/r8/final/official-e2e.json) · [长按菜单](../../../../../artifacts/album-chat-selection/r8/final/official-53-menu.png) · [建单回执](../../../../../artifacts/album-chat-selection/r8/final/official-53-receipt.png)

## 界面与数据

- 本地与网易云专辑共用长按菜单。单击播放、同名不同版本、原有喜欢状态、连续选曲与去重均有回归覆盖。自定义曲目行只保留操作时仍显示曲名，整行被明确隐藏时沿用用户的布局。
- 选曲明细按加入顺序显示曲名、歌手、专辑及来源，支持逐首移除。一次最多 50 首。混选本地和网易云时，各自建立歌单并核对曲序。测试覆盖账号切换、重试、同名版本和接近模型输入上限的选曲。模拟网易云服务另用 12 首歌核对有序写入与读回。
- 「AMI 助手」是同一列表的首项。阅读旧消息、发送新消息以及恢复滚动位置均经过验证。选项有透明背景与独立的触摸区域。按稳定截图采样，镂空图标对背景的对比度在浅色主题为 6.93:1，深色主题为 16.98:1。最终 Debug 包的深色主题选曲和输入定向操作 2/2 通过。[对比度采样](../../../../../artifacts/album-chat-selection/contrast.json) · [浅色助手](../../../../../artifacts/album-chat-selection/final53-chat.png) · [深色助手](../../../../../artifacts/album-chat-selection/finalDark53-chat.png)
- 保存和删除成功的提示默认在 3 秒后收起，遵循系统无障碍显示时长。写入失败的原因仍可阅读。竖屏定向测试 8/8；在实际 2400×1080 横屏及 200% 字号下定向测试 3/3，包含在选曲与输入之间返回、恢复键盘、从实际屏幕坐标点发送和本地歌单读回。[竖屏用例](../../../../../artifacts/album-chat-selection/final53.log) · [横屏环境](../../../../../artifacts/album-chat-selection/finalLand53-environment.json) · [横屏输入](../../../../../artifacts/album-chat-selection/finalLand53-typing.png)

## 构建与回归

仓库 Wrapper 的 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug` 和 `assembleMusicPreview` 均通过，JVM 测试 306/306，零失败、零跳过。Android lint 报告 0 项错误和 102 项警告。[最终构建记录](../../../../../artifacts/album-chat-selection/final-quality.log)

第一次全量仪器回归 355/356，唯一失败是关闭助手后立即断言宿主组件已经获得焦点。在独立模拟器的同一生产代码上复现后，将仪器测试改为等待 Android 把焦点交回实际目标。连续 3 轮均验证了同名组件的焦点区分，以及原组件被删除后回退到助手入口。[首次全量](../../../../../artifacts/album-chat-selection/complete-suite-first.log) · [焦点复验](../../../../../artifacts/album-chat-selection/focus-after-3.log)

更新断言后在 API 36 专用模拟器重新运行完整仪器套件，356/356 通过，用时 561 秒。再次构建得到的 MusicPreview APK 与已完成覆盖升级验收的文件摘要一致。[最终全量回归](../../../../../artifacts/album-chat-selection/complete-suite-retest.log)

本轮验证覆盖了专用模拟器的 Debug 仪器测试和原版优化包的本地实际操作。网易云写入使用模拟服务，本轮未使用真实网易云账号或调用在线模型，也未在实体手机上复测。
