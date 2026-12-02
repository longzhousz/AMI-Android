# AMI 0.6.0 验收

MusicPreview 优化包的应用名为 AMI，应用 ID 为 `com.longzhousz.ami.music`，版本为 0.6.0（54）。APK SHA-256 为 `9c0a606dccc1e7fc6175728cc2c99d7d21a62148766743823d17226c0bf09211`。

仓库 Wrapper 的 spotlessCheck、detekt、testDebugUnitTest、lintDebug、assembleDebug 和 assembleMusicPreview 通过。交付包签名证书与 0.5.0 相同。在 API 36 专用模拟器上安装旧版 0.5.0 后独立安装 0.6.0，两者具有不同的 Android UID，新版冷启动成功并进入前台。
