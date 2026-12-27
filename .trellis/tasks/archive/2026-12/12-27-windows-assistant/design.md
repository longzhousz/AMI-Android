# 方案

- 助手只持有当前交互结果与短期回执。沿用共享的队列批次和歌词位置模型，为点击、编号命令和翻页提供同一组校验。保留「问 AI」的显式联网行为。
- 将不依赖 Android 的 SceneController 与 SceneCodec 移入共享 JVM 源集，保留包名、Android 文件名、字段和值域。桌面用现有不可变曲库快照和本机文件适配 SceneGateway 与 ScenePersistence。
- 草稿操作由共享控制器串行处理。保存前校验来源与版本，播放前核对当前曲库，删除和助手请求替换播放队列需明确确认。窗口状态由 DesktopModel 管理。
