# 验证记录

- JDK 21 与仓库 Wrapper 通过 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleMusicPreview`。137 项 JVM 单测通过。
- 专用 Android 36 模拟器安装 Debug 包 `com.longzhousz.ami` 和测试包。`OnlineLibraryTest` 39 项及 `LocalLibraryLayoutTest` 3 项通过。网易云账号、歌单、专辑与歌曲响应均使用接口夹具。
- 截图检查浅色曲库结果、深色红心结果、320 dp 大字号部分失败页和指南针菜单。搜索控件改为采样独立根背景后，包含原渲染退出路径的六项定向用例全部通过。
- 真实网易云账号、大曲库首轮读取耗时和实体手机仍待验证。

日志和截图在本机忽略目录 `artifacts/netease-library-search-qa/`。
