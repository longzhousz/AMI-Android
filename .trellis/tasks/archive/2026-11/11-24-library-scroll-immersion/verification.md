# 验证记录

- JDK 21 与仓库 Wrapper 的 spotlessCheck、detekt、testDebugUnitTest、lintDebug、assembleDebug 和 assembleDebugAndroidTest 通过。140 项 JVM 单测通过。
- Android 36 专用模拟器通过 15 项定向仪器测试，覆盖四类浏览页、快速甩动与反向、详情原位返回、顶部及歌曲行菜单、搜索、下拉刷新、双击回顶与大字号。
- 将系统动画时长倍率设为 0 后，本地曲库和网易云「我喜欢」共 2 项测试通过。测试结束后已恢复系统设置。
- 保持联网曲库退场期间的玻璃采样后，复跑网易云相关 4 项用例通过。已查看浅色、深色和菜单截图。网易云使用接口夹具，真实账号、TalkBack 和真机表现仍待验证。
- 日志和截图保存在本机忽略目录 artifacts/library-scroll-immersion-qa/。
