# 应用内 Agent 体验

## 1. 适用范围

修改 AMI 助手、可发现的原生组件、用户体验文档，以及播放动作的事件绑定时，遵循本契约。外部交换目录的鉴权和确认规则见 [Agent Bridge](../../../docs/AGENT_BRIDGE.md)。

本文件记录现有代码的行为。统一材质、按来源配置可见性以及保留可移动的 AI 对话入口等产品要求，见[界面设计规范](../../../docs/UI_DESIGN.md)与[整页组件化实施顺序](../../tasks/11-25-ai-native-library-modularity/implement.md#整页组件化的实施顺序)。迁移后按实际行为同步本契约。

## 2. 入口

- `ExperienceCatalog.describe()` 导出当前构建登记的组件、属性、数据能力、来源和动作。新增组件在目录和对应原生页面登记，编排工具读取目录。
- `ExperienceChatClient.complete(apiKey, messages, tools)` 发送对话。生产客户端从官方 DeepSeek 接口读取 `tool_calls` 并按 `tool_call_id` 回送本机结果。[DeepSeek 工具调用](https://api-docs.deepseek.com/guides/tool_calls/)
- `ExperienceChatHost.context()` 在发送时捕获界面访问轮次、网易云会话和歌曲状态。`prepareMutation` 支持取消读取，完成准备后由短提交校验并发布回执。
- `ExperienceStateHolder` 持有只读 `state`，通过 `edit`、`save`、`activate`、`undo`、`cancelPreview` 更新。Compose 从该状态渲染自定义组件，并通过 `ExperienceRuntime.onButton` 执行最新按钮绑定。
- 对话浮层可能在测量过程中构建历史列表。使用 `requestScrollToItem` 在下一次布局定位新消息，避免同步测量重入。

## 3. 请求和存储契约

| 入口 | 输入与返回 |
| --- | --- |
| `get_capabilities` / `inspect_page` | 空参数。获取能力目录或当前 `visit`、`revision`、实例和命名体验。`instances` 描述画面，`fixedControls` 描述固定入口。`editableInstances` 给出与执行器一致的编辑顺序。`selectedInstanceId` 表示本轮开始前由用户长按选中的组件。`preview` 和 `dirty` 来自布局状态，`activeExperienceName` 在默认体验时为 `null`。 |
| `edit_layout` | `visit`、`revision`、`preview`、`operations`。新增默认追加，使用 `beforeId` 或 `afterId` 可相对已有组件定位。`index` 从零开始，移动使用移动后的索引。三种定位参数每项最多使用一种。一组操作先完整校验，再一次发布。每页最多 12 个实例，每组最多 24 个操作。 |
| `manage_experience` | `operation`、`revision`。可用用户给出的 `name` 保存，已有名称时可省略，未命名布局需由用户命名。切换须带 `id`，`default` 表示默认。应用写入成功并发布对应状态后返回回执。 |
| `playback_action` | `action` 仅接受登记的语义动作。即时重听捕获发送时的行首。界面按钮在点按时读取行首或本地收藏。`line_replayed` 回传 `positionMs` 和跳转时的 `playRequested`，播放或暂停状态保持。 |

体验存为 `noBackupFilesDir/experiences.json`，使用 `AtomicFile`。格式版本 `1`，最多 16 份，保存页面、实例、属性和绑定。草稿、预览、撤销快照和会话保留在内存。会话上下文与体验资料均使用最少的界面语义数据，密钥只用于 DeepSeek HTTPS 认证。

## 4. 错误矩阵

| 条件 | 行为 |
| --- | --- |
| 离开页面、账号换轮或提交修订过期 | 返回 `stale_page` 或 `stale_revision`。重新读取实际页面后可重新发起。 |
| 重复调用 ID 或重复的同参数写入 | 复用该轮回执。相同 ID 携带不同操作时报告冲突。 |
| 取消或断开模型请求 | 可中止尚未提交的调用。已提交的变更保留原生回执。 |
| 模型漏掉保存调用或写入失败 | 应用保留当前布局，分别显示 `no_operation` 或 `storage_failed`。有待保存修改时可直接使用原生「保存布局」，写入成功才出现 `experience_saved`。 |
| 未知组件、参数或动作 | 编辑按组拒绝，缺失的已保存组件在原位显示不可用。 |
| 文档未知版本或读取失败 | 保留原记录，显示默认体验；写入禁用。 |
| 当前歌词无有效时间或播放器不支持跳转 | 返回固定原因，保持播放位置。 |
| 本地收藏为空或无可读歌曲 | 返回固定原因，保持原播放队列。 |

## 5. 典型用例

- 新装或从旧版本升级时，默认布局由原生页面提供。
- Debug 和 AssistantTest 注册「曲目时长」，用于验证模型通过目录发现新组件。
- 原生整页浏览组件出现在 `instances`，自定义布局的编辑顺序以 `editableInstances` 为准。首次编辑时通过 `firstEditShowsCustom` 告知模型将切到自定义视图，普通曲库仍可通过固定入口打开。
- 长按选中绑定到当前访问轮次和实例 ID。布局重排保留目标身份。页面切换、体验切换、移除目标或关闭对话时清除选择。
- `ExperienceLayoutState.hasUnsavedChanges` 统一判断预览和草稿。无已确认的写操作、写操作失败或仍有未保存修改时，原生回执在前，模型自由文本归入可展开的 `ASSISTANT_DETAIL`。发送时已有待保存修改的对话需要本轮获得保存回执才恢复普通答复。无写操作时，会话历史包含固定 `no_operation` 状态供下一轮核对。
- 有名称的待保存布局可直接更新当前体验。首次保存打开命名输入，提交时沿用打开时的修订号。`manageInUi` 把预期修订交给状态持有者校验，`management` 流公开提交中状态及结果修订，重新打开面板可继续读取。布局已变化时保留名称并提示重试。显式提交预览须完成写入，已存布局与预览碰巧相同时同样适用。
- 取消预览恢复预览前的布局，撤销恢复上一组修改前的布局。再次点选当前已保存体验会保留撤销。默认体验固定在「我的体验」的首行。
- 唱片架配置 `source=netease`，底部按钮绑定 `shuffle_local_favorites`，展示与点按时的播放来源各自独立。
- 模型返回带旧 `visit` 的 `move` 时，整组编辑保持原状，当前界面可继续交互。

## 6. 验证要点

- Core 测试核对目录登记、成组编辑、实例 ID、解绑、预览、撤销、冷启动读取、未知版本和磁盘失败。
- 模型夹具核对多轮结果、重复操作、过期页面、取消和已执行的本机回执。模型声称已保存时，分别模拟漏调用、磁盘失败和成功重试，核对实际草稿、文件与回执。真实 API 验收记录具体模型和用例范围。
- Android 专用测试安装核对四处入口、会话接续、真实歌词时间、来源隔离、默认升级和外部 Bridge 回归。

## 7. 绑定示例

重听按钮保存 `binding: "replay_current_line"`。`ExperienceMusic` 在执行时验证歌曲、歌词版本、媒体命令权限和真实行首。体验文件只留动作引用，起点毫秒和歌曲身份由当前播放器在运行时提供。
