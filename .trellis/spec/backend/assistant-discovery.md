# 双端助手的查歌、聆听和选歌

## 1. 适用范围

修改 `MusicRequest.kt`、`ListeningQuestion.kt`、`SongAdvice.kt` 或任一端的助手卡片时阅读。Android 工具和页面校验见[应用内体验](ami-experiences.md)，桌面确认与队列见[Windows 助手](desktop-assistant-buttons.md)。

## 2. 入口

- `parseMusicLookup(input: String): MusicLookup?` 解析查找。`explicitNamedTrackRequest(input: String): NamedTrackRequest?` 解析明确点歌。`displayedTrackNumber(input: String): Int?` 只解析回复数字。Android 的多步骤请求还用 `requestedSearchSource(input: String): String?` 识别用户明确限定的来源。
- `parseListeningQuestion(text: String, previous: ListeningQuestion? = null): ListeningQuestion?` 只接收紧邻卡片的问题作为上下文。`ListeningBriefQuery(question, today)` 的汇总和排序使用同一数据库快照。
- `SongBrief.from(input)` 识别「AI 选歌」。`clarification` 处理缺失的本机信息。`prompt()` 和 `parse(content)` 只供这类显式请求使用。

## 3. 请求和返回

| 入口 | 契约 |
| --- | --- |
| 查找 | 保留原词。来源可省略，明确指定时只查这一来源。开头和结尾的来源要一致。查询不超过 100 字，数量 1 至 10，默认 5。Android 通过 Harness 查询，Windows 的独立结果最多 60 项，每页按请求数量显示。 |
| 多步骤查找 | 原页面工具集须允许查询。模型请求前把来源枚举收窄到授权的指定来源。执行前再用 `bindSearchSource` 检查实际参数，省略时补齐。「仅限本地」约束音乐查找，模型仍可能收到用户的复杂提问。显式的「不要联网」还禁止将未识别的查询交给模型。 |
| 聆听 | Android 复用 `stats.report`，新增 `{"window":"WEEK","topic":"SONGS","limit":3}`，三字段须齐全且不混用旧格式。响应和授权见 [Agent Bridge](../../../docs/AGENT_BRIDGE.md)。Windows 复用本机计数器。两端按实际时长统计。助手的时长在一小时内显示到秒。每行的分母是所选区间的总时长，包含未上榜和已失效曲目的历史。 |
| 离线要求 | 输入时的提示和提交前的检查都调用 `requestsOffline(input)`。检查整条消息，跳过配对的书名号和引号。选择「AI 选歌」「问 AI」或「追问 AI」后仍需尊重「不要联网」，不能因为已配置密钥或存在上一轮回答而发送。 |
| AI 选歌 | 请求是系统指令及 `{"request":"通勤时听两首轻快的歌"}`。换一组时增加 `exclude`，仅含最近十首的 `title` 和 `artist`。不附带工具、页面、附件、账号、聊天记录或聆听统计。 |
| 模型返回 | 接受 `{"songs":[{"title":"曲名","artist":"艺人","reason":"理由"}]}` 或 `{"question":"澄清问题"}`。最多五首。曲名和艺人必须可检索。建议不携带曲库 ID 或播放权限。对明确列出的《曲目》和标明歌手或艺人的「署名」按规范化后的完整名称排除。排除项不能充当已提供的参考曲。 |
| 选参考曲 | 当前曲目按展示时的名字固定。用户点「从最近常听里选」后才查询 `DAYS_7 / SONGS / 5`。对这五个位置先做有效性、同名重复和排除条件检查，不因候选不足扩大读取范围。选择一项只改草稿。后续显式发送的内容以最终编辑结果为准。模型返回的文字不能生成本机读取按钮。 |

## 4. 校验与错误

| 情况 | 处理 |
| --- | --- |
| 查询含凭据、链接或本机绝对路径 | 书名号不豁免安全检查。阻止查找。 |
| 多个来源冲突，或要求不联网且无法直接查找 | 两端在委托前检查 `musicSearchNeedsClarification`，提示只写一个来源和曲名。不得把条件当成默认来源的关键词。 |
| 指定来源未授权，或模型尝试把本地搜索改作公开搜索 | 缺少来源时不提供搜索工具。冲突返回 `music_source_conflict`，不访问其他来源。 |
| 点歌不唯一、响应被截断或部分来源失败 | 显示实际候选，等待用户选择。缺少授权时保留原队列。 |
| 只读来源 | Android 的 `available` 表示可以在 AMI 内播放。仅在本机用 `availableAtSource` 保留曲目在来源中的可用状态。按歌名或序号选择可用的只读条目时，交给 Harness 复核批次和授权，返回 `music_source_cannot_play`。不自动打开网页。真正不可用的版本仍返回 `online_track_unavailable`。 |
| 回复数字 | 核对当前结果类型、可见序号、批次和账号。聆听排行和模型建议的编号只能用来定位条目。 |
| 上期缺记录或计数器不完整 | 省略 `previousMillis`，不把缺记录解释为增长。缺少逐次数据时不推算播放次数。 |
| 账号变更、面板关闭、请求取消 | 校验原轮次和账号，停止提交过期结果。取消异常继续抛出。 |
| 模型返回操作、异常 JSON 或空候选 | 不执行，不展示伪造的成功。允许修改原条件，不自动重发。 |

## 5. 典型用例

- 「在本地找《回声》」只查本地。回复「第二首」须对应可见的真实版本。Android 通过原生批次提交，Windows 显示确认。
- 「搜《晚风》，仅限本地」只查设备。「搜《仅限本地》」查找书名号里的歌名。「搜适合散步的歌，不要联网」先请用户简化条件，不调用模型。
- 「本周听了多久」之后问「按艺人看」保留周期，问「上周呢」保留问题。转到其他主题后丢弃短回复的上下文。
- 在输入框把「追问 AI 先别联网」改成「AI 选歌 参考《不要联网》」。前者提示离线，后者仍是歌名。只编辑时两者都不发送。
- 「AI 选歌 根据我的听歌记录推荐」先在本机澄清。用户没有选曲和发送前，模型收不到曲名。

## 6. 回归检查

`MusicRequestTest` 和 `ListeningQuestionTest` 验证数字、书名号、否定和时间范围。`ExperienceChatHolderTest`、`ExperienceChatApiTest` 检查工具、附件隔离和实际请求体。`AssistantListeningTest`、`DesktopAiTest` 验证 SQLite 统计、模型状态和请求失败。`AmiExperienceFlowTest`、`AssistantPanelTest` 验证卡片、编辑、过期点击和大字体或窄窗口。

## 7. 容易出错的写法

直接把排序下标传给播放器，可能会选中上一批结果中的歌。先从卡片生成查询，再经当前来源核实版本。曲名始终作为数据传递，避免把它拼成指令重新解释。

```kotlin
val request = brief.rankLookup(index, source) ?: return
// 核对页面与来源后，交给本轮查询。播放另走真实搜索结果的校验。
```
