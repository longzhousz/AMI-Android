# 实施与验收

1. 复用本地与网易云的现有列表、网格和浮动顶栏。接入共享滚动观察、动画和独立采样层，接好菜单状态、详情交接和回顶。
2. 用现有 Compose 测试夹具补齐四类浏览页和滚动边界测试。使用 Android 36 专用模拟器复查布局、动效与菜单。
3. JDK 21 运行仓库 Wrapper 的 spotlessCheck、detekt、testDebugUnitTest、lintDebug、assembleDebug 和 assembleDebugAndroidTest。把实际验证范围保存在任务记录与界面说明。
