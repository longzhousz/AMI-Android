覆盖中文菜单读回和分隔操作、空曲库、来源切换、导入和助手行为。只验证 Windows 相关目录和桌面测试。

Windows 使用 AppendMenuW 注册 Unicode 文本并由系统绘制。自检通过 GetMenuStringW 核对普通菜单和锁定歌词时的菜单。实际显示和点击仍以 Windows 桌面为准。

本地 162 项桌面和 43 项共享桌面测试通过，覆盖目录不可用、空目录、首次导入、移除最后一曲、已登录恢复、助手分类切换、实际 Compose 顶栏和托盘操作。Spotless、detekt、actionlint 和安装流程离线模拟通过。Windows 原生调用和 MSI 测试交由 Windows 工作流验证。
