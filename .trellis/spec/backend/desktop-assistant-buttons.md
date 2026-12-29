# Windows 助手和双端听歌按钮

## 适用范围

修改 Windows 助手、选曲草稿、持久化和播放入口时先查阅本页。Android 的组件和工具调用还遵循[应用内助手契约](ami-experiences.md)。

## 入口

- `Assistant.send` 先检查接力码，再识别显式模型请求和本地指令。快捷键、快捷指令及点选都使用同一个助手实例。`AssistantPanel` 读取临时输入、选择范围和最近一轮结果。
- `QueuePanel` 与 `queueCommand` 使用 `DesktopModel` 校验读取权限，`DesktopPlayer` 在播放线程核对目标。原队列的插入、移动和移除统一经过 `QueueChange`。
- `SceneController` 位于共享 JVM 源集。`SceneSpec`、`SceneDraft`、`SavedScene` 和 `SceneGateway` 位于公共源集。Android 装配 `SceneMusicGateway` 和 `SceneStore`，Windows 装配 `DesktopSceneGateway` 和 `DesktopSceneStore`。
- 桌面入口为 `SceneBoard`、`ButtonPreview` 和 `ButtonCommands`。`DesktopButtons` 在访问、异步读取和播放前检查当前曲库与用户操作。

## 找歌与显式 AI 对话

查歌、聆听和推荐复用[双端助手契约](assistant-discovery.md)。`MusicPage` 持有查询时的来源快照。点击、翻页和确认前校验页面、可见编号与曲库或账号。更换来源后不能用旧序号控制新的结果。

`问 AI` 只带本次提问。`追问 AI` 仅允许携带当前可见的一轮问答。`DesktopAi.discuss` 校验 `MusicAnswer.revision` 引用。更改凭据或模型后返回 `EXPIRED`，不能向新配置重发旧问答。`hasKey` 只控制配置引导，调用时直接读取所选凭据。`DesktopAiTest` 覆盖初次加载时立即提问和追问过期。

快捷键或按钮改写文字使用 `assistant.onTurn(turn) { suggest(text) }`，保留现有草稿。选择参考曲、修改要求及无匹配时的改写都等用户主动发送。`AssistantPanelTest` 按窄窗和宽窗验证旧回调失效。

## 数据契约

- `QueueChange(song, from, to)` 中 `from` 为空代表插入，`to` 为空代表移除。移动使用最终下标。只保留最近一次修改的反向操作。点击和助手采用原队列编号，播放器内部用从 0 开始的下标。`queueRevision` 与当前项一起防止误操作。
- `SceneCodec` 的版本仍是 1。桌面在本机目录下用 `listening-scenes.json`，手机沿用 `noBackupFilesDir` 内原文件。两个设备独立保存。不能在桌面导入带在线账号归属的记录。文件大小上限为 8 MiB。
- Windows 本地专辑取专辑键的摘要，歌单使用稳定的数据库 ID，收藏使用固定值 `favorites`。桌面录音标识由本机曲目 ID 和元数据摘要构成。曲目 ID 区分 CUE 分轨，摘要绑定标题、艺人、专辑、分轨起点和时长。不保存文件路径。
- 新增来源时沿用 `SceneSpec.problem()` 的名字、来源数量和分钟数约束。多个来源按录音引用去重。草稿修改需要最新的 revision。必听可来自预览之外，排除项不得出现在保存的曲序里。

- 双端精确指令中的序号用共享的 `COMMAND_NUMBER` 和 `commandNumber`。只解析匹配的数字字段。搜索词、歌词、歌名和按钮名不能整句替换。播放位置和相对跳转分别使用 `positionMs`、`offsetMs`。
- 桌面临时排歌和听歌按钮使用相同的 `LISTENING_TIME` 与 `listeningMinutes`。校验小时组合的分钟范围与总时长，再更新草稿。

## 校验与失败处理

| 状态 | 结果 |
| --- | --- |
| Ctrl + J 或跨越窄窗断点 | 重获输入焦点，保留未发送文字和选区 |
| 关闭助手或账号退出 | 释放输入，取消旧请求，使确认和旧页操作失效 |
| 队列中重复的歌曲 | 使用本页的实际队列编号与修订，不将页内索引当作队列编号 |
| 切歌、改队列或切换歌词文档 | 暂停旧结果操作，允许重新查询 |
| 移除后文件失效、退出账号或新一轮扫描丢失对应项 | 拒绝撤销，不能恢复已丢失的来源 |
| 按歌名添加 | 本地唯一完整匹配才可确认，禁止与在线队列混排 |
| 用户手动编辑助手预览 | 草稿摘要按同一个草稿 ID 更新，保存与播放确认按 revision 失效。其他指令的回复不跟随草稿 |
| 草稿曲序为空 | 暂停保存与播放提示，保留修改、重选和放弃。用户主动重选空的纯本地草稿时重新查询来源。若含在线来源或曲序非空，继续复用候选快照 |
| 同名来源、版本不唯一或来源缺失 | 拒绝猜测，显示选择提示 |
| 必听或固定曲目已不可用 | 拒绝保存或播放，保留当前草稿或原队列 |
| 读取异常、未知版本、文件被外部修改 | 保留原内容，提示重试。写入需持有同目录文件锁，先同步临时文件，再原子替换 |

## 场景

拖动由队列视口接管，避免原行滚出屏幕时手势丢失。松手时才修改队列。筛选、关闭面板或改变播放目标会取消拖动。列表节点在筛选和编辑时保持挂载，异步搜索只读当前版本的歌曲快照。切歌后旧结果、旧拖动和撤销均失效。

临时按时长排歌沿用列表的当前范围。带名称的助手请求创建独立草稿。手动点击已保存的按钮会播放，助手替换队列、删除或写入前要求确认。界面离开或请求撤销后不能继续发起新动作。已完成的原子写入仍需同步当前账号的可见状态，旧请求无权显示回执。

## 回归测试

- `QueueChangeTest` 检查重复项的所有位置组合和逆操作。`QueuePanelTest` 在离屏 Compose 场景模拟拖放、来源变化、筛选移除、撤销和文件失效。
- `AssistantTest` 验证翻页、原编号、过期点击、草稿及接力码保护。
- `DesktopButtonsTest` 和 `ButtonCommandsTest` 验证来源合并、记录恢复、草稿修改、外部写入、取消、错误账号与缺歌处理。
- `DesktopPlayerTest` 验证播放线程再次核对队列。`SceneControllerTest` 继续检查 Android 已有文件、作用域、并发和撤销语义。

## 常见错误与修正

移动时不要用 `indexOf(song)` 找回播放项。同一录音可以重复入队，必须按移除和插入位置推算当前下标。编辑时复用已加载的播放会话和进度，不能调用整队重播。

列表筛选后不能用行号重建播放命令。传入显示时的页对象和实际编号，允许现有校验逻辑判定是否仍然有效。

```kotlin
assistant.activate(displayed, track.number, ResultAction.Next)
```

草稿操作交给控制器，用当时看到的版本。如果修改结果尚未保存，不能提前替换播放队列。

```kotlin
buttons.act { guard -> move(draft.revision, from, to, guard) }
```
