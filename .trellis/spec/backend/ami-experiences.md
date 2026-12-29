# 应用内 Agent 体验

## 1. 适用范围

修改 AMI 助手、可发现的原生组件、用户体验文档，以及播放动作的事件绑定时，遵循本契约。外部交换目录的鉴权和确认规则见 [Agent Bridge](../../../docs/AGENT_BRIDGE.md)。

间距、材质和安全位置等视觉要求见[界面设计规范](../../../docs/UI_DESIGN.md)。组件的稳定标识、限制和布局读写以本契约为准。

## 2. 入口

- `ExperienceCatalog.describe()` 导出当前构建登记的组件、属性、数据能力、来源和动作。新增组件在目录和对应原生页面登记，编排工具读取目录。
- `ExperienceChatClient.complete(apiKey, messages, tools)` 发送对话。生产客户端绑定发送时的厂商、模型和凭据代次。根据官方协议读取结构化工具调用，按原调用 ID 回送本机结果。仅支持文本的配置不发工具定义。切换厂商、模型或更换凭据后，旧响应不得发起新工具操作或向新厂商发送历史。
- `ExperienceChatHost.context()` 在发送时同步捕获界面访问轮次、网易云会话、歌曲、可见批次和工具。页面的来源列表、模型的工具定义和 `ExperienceChatContext.tools` 的动作查找使用一次可见能力目录。工具层用捕获的导出名解析本轮请求。原生执行、已选对象和确认仍按实时状态核验。`prepareMutation` 支持取消读取，完成准备后由短提交校验并发布回执。
- `ExperienceStateHolder` 持有只读 `state`，通过 `edit`、`save`、`activate`、`undo`、`cancelPreview` 更新。Compose 从该状态渲染默认与自定义组件。手动编辑调用 `ExperienceRuntime.editLayoutInUi(page, operations, revision, preview)`，模型通过 `edit_layout` 调用同一个校验器。原生按钮通过 `ExperienceRuntime.onButton` 执行当前绑定。
- `ExperienceChatHolder` 在内存中持有一份未发送文字、文字选区及按曲目身份去重的有序歌曲附件，输入与发送均复核账号轮次。阅读锚点按对话标识和账号轮次恢复。面板收起结束当前访问并拒绝待确认请求，正在处理的对话通过原持有者发布回执。
- `row` 和 `column` 的 `gap`、`sectionGap` 与 `surface` 取值由组件目录提供。相邻子组之间使用组间距，跨行时使用相同的垂直间距。手动属性菜单和助手提交共用校验与渲染解析。页面检查的 `measuredGroups` 返回本次页面实际测得的行数和组内间距，以及配置解析出的组间距和表面角色。
- 对话浮层可能在测量过程中构建历史列表。使用 `requestScrollToItem` 在下一次布局定位新消息，避免同步测量重入。
- `AmiApp` 根据 `AmiViewModel` 的全局设置渲染唯一的 AI 入口。`assistantButtonEnabled` 缺省为关闭。关闭时隐藏浮动入口及布局长按唤起，`LocalAssistantClearance` 归零。布局缺少设置时从应用外壳提供恢复入口。启用时按实测大小保留控件空间，入口位置独立于页面滚动和播放器动画。
- 模型密钥、连接测试、AI 翻译和外部 Agent 配置集中于「设置 → AMI 助手」。网易云登录和 QQ 音乐个人 Key 集中于「设置 → 账号」。对话的密钥配置和原生登录快捷操作导航到对应设置页。
- `ami_assistant.properties.position` 继续接受原有五个值。各值以系统安全区为参照，`toolbar` 表示顶部居中。用 `configure` 改变固定坐标，组件的数组顺序供其他工具栏和内容控件使用。页面和长按目标继续从 `ExperienceRuntime.context()` 传给模型。

## 3. 请求和存储契约

| 入口 | 输入与返回 |
| --- | --- |
| `get_capabilities` / `inspect_page` | 无参数获取类型索引或当前页。按 `area` 获取完整能力，按 `nextOffset` 续读。页面较大时提供实例索引，用 `inspect_page(area, instanceId)` 获取单个实例的完整属性、绑定和可见性。页面回执包含 `visit`、`revision`、实例和命名体验。`instances` 描述当前页面内容，`editableInstances` 是该页可编辑的实例顺序。`shell` 给出当前体验中启用的原生控件顺序，`sources` 给出登记来源及可见性。`selectedInstanceId` 来自打开此轮对话时的长按选择。`preview` 和 `dirty` 来自布局状态，`activeExperienceName` 在默认体验时为 `null`。 |
| `edit_layout` | `visit`、`revision`、`preview`、`operations`。一次编辑一个目标页。组类型、原生槽及可配置属性通过目录发现。普通页最多 32 个节点，根成员为第 1 层，最多 4 层。外壳最多 64 个节点，每批最多 24 个操作。 |
| `manage_experience` | `operation`、`revision`。可用用户给出的 `name` 保存，已有名称时可省略，未命名布局需由用户命名。切换须带 `id`，`default` 表示默认。应用写入成功并发布对应状态后返回回执。 |
| `playback_action` | `action` 仅接受登记的语义动作。即时重听捕获发送时的行首。界面按钮在点按时读取行首或本地收藏。`line_replayed` 回传 `positionMs` 和跳转时的 `playRequested`，播放或暂停状态保持。 |
| `online_search` | `query` 为 1–100 字符，`limit` 为 1–10 的整数，缺省为 3。`source` 可选，使用 `musicSources` 中的来源 ID。`kind` 可为 `track` 或 `album`，`scope` 可为默认的 `auto` 或显式的 `public`。非空时返回 `online_search_results` 和 `{batchId, tracks:[{number,type,source,title,artist,album,available}]}`，空时返回 `online_search_empty`。`available` 表示 AMI 内部播放可用。有官方歌曲页可打开的候选同时提供 `canOpenInProvider=true`。 |
| `online_play` | `batchId` 必须匹配发送此轮时仍可见的候选批次，`number` 从 1 开始。模型按序号选曲时必须与用户明确说出的序号一致。对明确的按名点歌，原生层可以在同一轮从新的已展示批次中解析唯一吻合的曲目，再提交该曲目的序号。没有候选时可省略批次以取得拒绝回执。准备阶段复查所选歌曲权限。提交阶段复查会话与批次。原生入口接收后回传 `online_play_submitted`，播放器状态负责汇报起播。 |
| `load_skill` | `name` 只接受 `find-and-play-music` 或 `edit-layout`。从 `assets/assistant-skills/<name>/SKILL.md` 读取工作流，返回 `skill_loaded`。 |

模型可为独立的查歌、选曲或指定相对顺序的加歌调用设置 `finishAfterResult=true`。唯一实质操作发布原生结束回执后，Kotlin 和 ADK 运行时都会直接结束该轮。查歌与选曲的结束回执分别为 `online_search_results` 和 `online_play_submitted`。顺序加歌的结束回执为 `playlist_order_verified` 或 `playlist_order_unverified`，都直接展示原生的曲序核对状态。[歌单曲序契约](harness-kernel.md#自建歌单与组合整理)

体验存为 `noBackupFilesDir/experiences.json`，使用 `AtomicFile`，最多 16 份。版本 `3` 以先序实例列表保存页面树。子项的 `parentId` 引用同页父组；根项省略该字段。版本 `2` 的有序项读为根成员，保留 `pages.shell`、`hiddenSources`、显式空白页与旧复合控件。读取或取消预览保留原字节，主动保存后写版本 3。版本 1/2 读者打开版本 3 时进入只读保护，回退版本需保留版本 3 读取器。读取版本 `1` 时保留页面顺序与绑定，外壳和来源可见性取默认值。`pages.shell` 缺省时使用内置模板，显式空值只补上可用的 `ami_assistant`。草稿、预览、撤销快照和会话保留在内存。会话上下文与体验资料均使用最少的界面语义数据。页面快照、选曲与历史原生回执以用户角色的 JSON 数据发送，系统消息只包含固定指令。DeepSeek 和 QQ 音乐 Skills 分别使用独立的 `SecretStore`，密钥加密保存在 `noBackupFilesDir`，只发送到各自的官方 HTTPS 认证端点。

### 树编辑与恢复

- `add` 省略父组时放在根。`move` 省略父组时在原父组内排序，显式 `parentId: "$root"` 可移回根。`index`、`beforeId`、`afterId` 最多一个，均对应目标父组的直接子项。指定父组并省略锚点时追加。移动组保留子树；移除组移除其子树；带子项的组只能直接替换为组。
- `row` 在宽度不足时换行，`column` 纵向布局。两者支持 `gap`、`align`、`surface`。空组、被隐藏祖先的成员保留在 `editableInstances`，用户可添加成员或恢复权限后再次看到。未知组件保存属性与绑定，在可显示位置作为不可用项呈现。
- `{"op":"expand","id":"controls"}` 将播放器复合实例展开为确定的子项，保留该实例 ID 作为外层纵向组，原绑定和外壳显隐继续生效。对页使用单条 `reset_page` 恢复默认，或在播放器使用单条 `player_sample` 和 `name=commute|lyrics_first` 载入样例。两者沿用预览、保存和一步撤销。
- 默认播放器通过 `ExperienceLayout.nativePlayerLeaf` 为喜欢、上一首、播放或暂停、下一首返回实际展开时使用的实例 ID。选中只设置会话的 `selectedInstanceId`。`inspect_page` 保持 `layoutMode=native_default` 并返回 `nativeSelection=true`。`instances` 描述当前可见项，`editableInstances` 提供编辑树，首次展开才出现的组与歌词区标记为 `visible=false`、`hiddenReason=on_first_edit`。
- 首次移动虚拟目标时，手动编辑与 `edit_layout` 在同一批中展开并修改。预览成功只增加一次修订，整批失败保留原生布局，取消预览或一步撤销可恢复原状。只有显式保存才写入体验文件。离开页面、切歌、账号或操作权限变化时清除现场选择。提交时复核访问轮次与布局修订，旧目标须重新选中。
- 可定位的操作错误回传从 0 开始的 `operationIndex` 和已知的 `instanceId`。`invalid_placement` 对已识别类型给出 `validAreas`；当前页支持且仅允许根级时还给出 `validParentIds`。无效父组、跨父组锚点、自身后代、超过深度和替换非空组分别返回 `invalid_parent`、`invalid_anchor`、`layout_cycle`、`layout_depth`、`group_not_empty`。批内候选出错时整组丢弃。

## 4. 错误矩阵

| 条件 | 行为 |
| --- | --- |
| 离开页面、账号换轮或提交修订过期 | 返回 `stale_page` 或 `stale_revision`。重新读取实际页面后可重新发起。 |
| 模型调用未经本轮展示的原生别名，或已展示别名在执行时已不可用 | 返回 `unknown_tool`。新启用的来源在下一次发送进入来源列表与工具定义。 |
| 重复调用 ID | 同一轮内相同 ID、动作和参数复用回执。相同 ID 携带不同操作或参数时报告冲突。不同 ID 分别执行原生校验。 |
| 取消或断开模型请求 | 可中止尚未提交的调用。已提交的变更保留原生回执。 |
| 模型漏掉保存调用或写入失败 | 应用保留当前布局，分别显示 `no_operation` 或 `storage_failed`。有待保存修改时可直接使用原生「保存布局」，写入成功才出现 `experience_saved`。 |
| 未知组件、参数或动作 | 编辑按组拒绝，缺失的已保存组件在原位显示不可用。 |
| 删除、替换或绑定 `ami_assistant` | 返回 `assistant_required`，本组保持原状。助手允许移动并配置 `position`、`icon`、`label`。空文案恢复为图标入口。 |
| 对未登记来源配置可见性 | 返回 `unknown_source`，本组保持原状。 |
| 文档未知版本或读取失败 | 保留原记录，显示默认体验；写入禁用。 |
| 当前歌词无有效时间或播放器不支持跳转 | 返回固定原因，保持播放位置。 |
| 本地收藏为空或无可读歌曲 | 返回固定原因，保持原播放队列。 |
| 已退出网易云或账号访问轮次变化 | `online_login_required` 或 `online_stale_account`。丢弃旧查询或选择，账号变化时从对话移除旧候选列表。 |
| QQ 音乐 Skills Key 更换、移除或被接口明确拒绝 | 旧候选的凭据轮次失效，点按旧项提示重新搜索。接口拒绝时显示 `qq_music_key_rejected`。 |
| 批次失效、序号越界或选项不可播 | `online_stale_results`、`online_invalid_number` 或 `online_track_unavailable`。当前播放保留，本轮结束选歌。 |
| 用户要求先看、选歌意图不明确，或模型传了另一个序号 | `online_play_intent_required` 或 `online_play_number_mismatch`。歌曲和队列保留。 |

## 5. 典型用例

- 新装或从旧版本升级时，默认布局由原生页面提供。
- Debug 和 AssistantTest 注册「曲目时长」，用于验证模型通过目录发现新组件。
- 原生整页浏览组件出现在 `instances`，自定义布局的编辑顺序以 `editableInstances` 为准。`firstEditShowsCustom` 表示内容编辑后将进入自定义视图。`open_native_library` 和 `return_to_custom_library` 可在外壳里分别管理。
- 在外壳用 `{"op":"hide_source","id":"local"}` 隐藏本地，用 `show_source` 恢复。来源可见性仅过滤体验的渲染，数据、账号授权和媒体播放由原有业务持有。修改 `album_shelf.properties.source` 只会改变该架的内容来源。
- 外壳的内置实例以类型作为稳定 ID。用 `{"op":"add","id":"library_search","type":"library_search"}` 恢复搜索。`{"op":"clear_optional"}` 一次清空其余外壳控件，保留助手的位置与属性。重新启用一个内容容器时，原先保存的自定义页可再次展示。
- `library_search` 管理曲库搜索，`favorites_search` 管理「我喜欢」内的搜索，`discover_search` 管理发现菜单里的网络搜索。两种自定义页面分别由 `library_content` 和 `player_content` 管理。重新启用导航或设置入口时沿用对应内容容器的显隐选择。
- 体验文件加载完成后呈现体验中的页面内容。在隐藏来源导致详情退场时，旧详情留在自己的转场分支，避免和曲库首页共享同一个 `SaveableStateProvider` 键。移除播放队列入口会关闭队列面板，实际队列保留原索引。
- 长按选中绑定到当前访问轮次和实例 ID。布局重排保留目标身份。页面切换、体验切换、移除目标或关闭对话时清除选择。
- `ExperienceLayoutState.hasUnsavedChanges` 统一判断预览和草稿。无已确认的写操作、写操作失败或仍有未保存修改时，原生回执在前，模型自由文本归入 `ASSISTANT_DETAIL`。本次打开面板后新发起一轮的说明直接显示，历史说明默认折叠并可按条展开。发送时已有待保存修改的对话需要本轮获得保存回执才恢复普通答复。无写操作时，会话历史包含固定 `no_operation` 状态供下一轮核对。
- 有名称的待保存布局可直接更新当前体验。首次保存打开命名输入，提交时沿用打开时的修订号。`manageInUi` 把预期修订交给状态持有者校验，`management` 流公开提交中状态及结果修订，在面板上显示的保存、删除成功反馈按事件消费，默认三秒，遵循系统无障碍超时。布局已变化时保留名称并提示重试。显式提交预览须完成写入，已存布局与预览碰巧相同时同样适用。
- 取消预览恢复预览前的布局，撤销恢复上一组修改前的布局。再次点选当前已保存体验会保留撤销。默认体验固定在「我的体验」的首行。命名体验可长按并确认删除，持有者按 ID 和修订号提交。删除其他条目保留当前布局、撤销与预览基线。删除当前条目时，在同一次持久化更新中清除选中 ID 并回到默认。
- 唱片架配置 `source=netease`，底部按钮绑定 `shuffle_local_favorites`，展示与点按时的播放来源各自独立。
- 模型返回带旧 `visit` 的 `move` 时，整组编辑保持原状，当前界面可继续交互。
- 当前页面数据的 `musicSearch` 保留最近一批的短编号与展示字段。原始曲目、账号与音源资料留在本机。收起助手或取消未完成的同账号重搜后，仍可引用最近展示且未过期的一批。新结果替换旧批次，空结果使旧批次失效。原序号以展示顺序为准，构建队列时再过滤不可播放项。[Harness 能力契约](harness-kernel.md)
- 查找按真实来源和类型发布原生候选。个人曲库、红心和收藏、公开目录按顺序读取。选择混合来源中的歌曲时，播放队列只使用与所选歌曲同一来源的可播曲目。同一轮内，模型换关键词重试并收到相同的搜索状态时，界面只展示一条提示，每次调用仍向模型返回原生回执。后续轮可以提交一次指定项，相同调用 ID 的重试复用既有回执，同轮其他播放调用返回已处理。出现拒绝时不替换歌曲。同一轮的已提交回执和列表直接显示，起播以播放器状态为准。
- QQ 音乐 Skills 查歌当前用于 Debug 和 AssistantTest 的应用内助手。用户点按「在 QQ 音乐打开」时，原生层按当前凭据轮次、批次号和显示序号重新解析，打开对应版本的官方 HTTPS 歌曲页。歌曲页地址、`songMid` 和个人 Key 留在原生接入层。登录、播放和权益判定在 QQ 音乐侧完成。
- `CloudMusic.verifyAgentTrack` 固定网易云访问轮次，读取所选曲目的最新权限和实际时长。明确授权后才复用同账号完整音频缓存，否则用现有原生音源解析验证完整可播。准备阶段可取消，试听、短音源和拒绝回执保持当前队列。Bridge 在准备后于同一结算边界复查权限并提交。

## 6. 验证要点

- Core 测试核对目录登记、成组编辑、实例 ID、解绑、预览、撤销、冷启动读取、未知版本和磁盘失败。对第三来源夹具复用 `hide_source` 和 `show_source`，验证旧体验迁移及空外壳保存。
- 模型夹具核对多轮结果、重复操作、过期页面、取消和已执行的本机回执。模型声称已保存时，分别模拟漏调用、磁盘失败和成功重试，核对实际草稿、文件与回执。真实 API 验收记录具体模型和用例范围。
- Android 专用测试安装核对四处入口、会话接续、真实歌词时间、来源隔离、默认升级和外部 Bridge 回归。
- 助手与 Bridge 用同一组合成歌曲核对所选标识、队列和两个 Bridge 权限。模拟账号切换、取消准备、序号越界、不可播和重复调用，检查提交次数与最终播放器状态。运行时对照用同一 `ExperienceTurnExchange` 输送模型请求和执行守卫，比较相同场景。

## 7. 绑定示例

重听按钮保存 `binding: "replay_current_line"`。`ExperienceMusic` 在执行时验证歌曲、歌词版本、媒体命令权限和真实行首。体验文件只留动作引用，起点毫秒和歌曲身份由当前播放器在运行时提供。

显示第 2 项后，第二轮用 `{"batchId":"b1","number":2}` 选择。第 1 项不可播时仍选择原第 2 项。先滤掉不可播放项再按第 2 项取歌会错选版本。

## 对话、预览和失败恢复

查歌和选歌遵循[双端助手契约](assistant-discovery.md)。`ExperienceChatHolder` 在发送模型工具清单前用 `RequestedChanges.advertises` 过滤。即便模型调用清单以外的工具，执行前仍由 `Turn.refusal` 核对操作名及原始参数。`INSPECT` 只许读取，`PREVIEW` 的布局参数须是布尔值 `true`，周歌单只能预览。

只剩写入工具时，过滤后走纯文字请求。意外返回工具调用按 `INVALID_RESPONSE` 拒绝。有查询工具时，每次禁止的调用都应得到工具回执，重复的 `inspection_only` 提示在界面上只展示一次。`ExperienceChatHolderTest` 分别覆盖这两条路径。

只允许把紧邻、无回执的失败问题恢复到空白输入框。已有原生回执时保留结果并提示核对。取消或中断且没有回执的请求不得进入后续模型上下文。

## 原生确认与系统页面

应用内模型的工具能力由服务协议和用户对完整型号的本机设置共同决定。文字模式使用简短上下文提示，HTTP 请求省略工具定义；客户端和回合运行时均在写历史及执行前拒绝意外的工具调用。切换模式使已发助手请求与待确认操作失效，保留翻译配置和用户明确发起的原生选曲建单。

长耗时工具应声明 `ExperienceChatTool.cancellable=true`。删除、清理或组合写入可从 `ExperienceChatReceipt.confirmation` 发布原生对话。只有 `ExperienceChatHolder.finishConfirmation(true)` 才能执行确认回调，账号变化和面板关闭会取消待确认项。同一批次已有待确认写入时，后续写入返回 `confirmation_pending`。中断的组合写入提供逐项原生回执。

`ami_system` 的 `open_native` 为一次性导航。AmiApp 消费请求并调用官方登录、现有文件夹授权、备份 SAF 选择或原生更新界面。模型参数只描述目的地；Activity Result 和业务持有者处理结果。缓存清理用预估票据绑定实际可清文件，确认后重核快照。歌词翻译绑定发送时的媒体 revision，换歌后不发布上一首的译文。

## 本地曲库顶部分段

`source_switch` 和 `library_mode` 是外壳实例。默认本地曲库可同时显示「本地／网易云」和「专辑／歌曲」，按两项在 `pages.shell` 中的相对顺序分配首行和次行。一次 `move` 可以交换两组；查看布局和预览沿用当前来源、搜索和视图状态。曲库页正文与已有命名体验不需要迁移。

`inspect_page` 在曲库、搜索或外壳区域返回 `libraryHeader`。它描述本地原生曲库顶栏，列出两项的实例 ID、实时可见性、隐藏原因、相对锚点和恢复 ID。当前处于网易云、收藏、详情、自定义首页或工具栏已随列表收起时，按真实画面报告。只有配置了两组且启用两个来源才给出对方的锚点；设置页也能为下一次进入本地曲库预设顺序。

## 播放器、阅读与设置返回

### 适用范围

修改自定义播放器呈现、助手会话列表、账号设置快捷入口或 Agent 设置的待确认列表时，沿用以下契约。

### 接口

- `ExperienceCatalog.projectCustomPlayer(layout)` 返回有序的播放器实例、每项的可渲染状态及最终歌词索引。原生默认播放器沿用原生分支。
- `ExperienceChatHolder.state` 发布会话内稳定消息 ID。候选页打开前调用 `canOpenResultPage(messageId, batchId, number)`，再由 Harness 核对当前凭据和候选。
- `SettingsVisit` 保存来源页面、播放器恢复标记、设置目标及修订。`AgentBridge.pendingConfirmations` 发布只读的可确认请求快照。

### 状态边界

- 源可见性在原实例上计算。旧组件可渲染失败时保留占位与原编辑信息。歌词按钮只引用投影中可渲染的歌词。
- 阅读只保存不含正文的会话标识、消息 ID、偏移、已读位置及展开项。进程重建后的新会话采用新标识。导航请求和账号轮次留在内存。
- Bridge 在修改待确认集合的锁内发布 ID、动作与安全展示标签。执行前复核时间、授权与权限。前台交换目录扫描仍负责发现文件。

### 边界用例

| 条件 | 原生结果 |
| --- | --- |
| 在旧消息处收到新结果 | 稳定项保持位置，按需显示「查看新消息」。锚点移除时移到随后仍存在的消息，或当前最后一条。 |
| 重复打开快捷设置 | 保留首次来源。返回时读取仍可达的页面和当前歌曲。 |
| 已领取、授权撤销或过期 | 已领取项离开待确认快照。撤权和过期按 Bridge 的终态处理。 |

### 示例与检查

隐藏唯一歌词来源且只剩歌词切换键时，自定义控制行收起。投影测试核对可见 ID、最终歌词索引和编辑顺序，对应 Compose 夹具核对实际行。

阅读夹具用相同文字的不同 ID 追加，检查像素偏移、裁剪回退和复开。设置夹具从专辑和播放器进入账号，检查系统返回、保存状态恢复及歌曲消失。Bridge 夹具验证独立订阅、重复确认、跨入口取消与虚拟时钟过期。

### 实现约束

消费者直接读取共享投影和状态流。需要变更可见状态时修改其持有者并验证两个入口，避免在播放器另加过滤或让设置定时重读 `requestInfo()`。
