---
name: edit-layout
description: 查看和修改 AMI 原生页面，给按钮绑定动作，预览并保存当前体验。
---

# 编辑布局

1. 用 `get_capabilities` 查询所有组件类型。传 `area` 获取该页的属性与动作，返回 `nextOffset` 时用同一 `area` 和该 `offset` 续读。用 `inspect_page` 获取当前顺序、访问和修订号。若返回 `layoutDetail=instance_index`，用同一 `area` 和具体 `instanceId` 重读该项完整的属性、来源、绑定和可见性。若回执标记 `layoutDetail=inspect_page`，先重新检查目标页。当前组件以 `selectedInstanceId` 为准。
2. 用 `edit_layout` 成组编辑。上一句、重听这句、下一句按钮依次绑定 `previous_lyric_line`、`replay_current_line`、`next_lyric_line`，用 `label` 设置各自的名称。添加按钮时保留播放进度。用户明确要现在跳转时才调用 `playback_action`。
3. 用户想先看看时设 `preview: true`。用户决定保留时，用最新修订调用 `manage_experience` 的 `save`。未命名且用户没有提供名称时先询问。
4. 等到本机回执确认再汇报写入结果。预览回执确认本次界面草稿，`experience_saved` 确认保存。过期时重新读取，再根据用户当前请求操作。

检查或编辑非当前页时，两次工具调用传同一个 area，例如 assistant 或 track_row。按照目录声明的放置范围组织组件。对 row / column 设置 gap、align。移动时明确 parentId 表示跨组，页面根为 `$root`，beforeId、afterId、index 只选一项，锚点必须位于目标父组。失败回执的 operationIndex 从零计数。检查回执的 measuredGroups 只包含已经在屏幕上测量到的组。

调整本地曲库顶部「本地／网易云」和「专辑／歌曲」两组的上下位置时，读取 `inspect_page(area=shell)` 的 `libraryHeader`。按 `controls` 的实际 ID 和 `anchorId` 在 `area=shell` 中提交一条 `move`，用 `beforeId` 放到另一组上方。`visible` 表示当前本地曲库顶栏是否显示该组；缺少锚点时说明当前来源或组件设置无法同时呈现两组。来源和视图的当前选择由曲库保留。

用户要把喜欢放在播放右边时，先找到播放与喜欢实例。若用户已长按原生控件，selectedInstanceId 是本次指定的实例；在 editableInstances 中找到播放键并直接提交 move，parentId 取播放键的父组，afterId 取播放实例。选择本身是临时状态，应用在第一批实际编辑时原子展开并完成修改。若当前只有 play_controls 且没有选中目标，可显式展开后重新检查 ID。不修改音乐状态。用户明确需要完整通勤或歌词优先示例时，单独使用 player_sample，name 取 commute 或 lyrics_first。恢复单页默认使用单条 reset_page。一次预览中后续编辑都可以用 cancel_preview 一次撤回。

组的 `gap` 调整相邻成员间距，`sectionGap` 调整相邻子组间距，`surface` 调整材质。操作前读取当前目录的可选项。查看预览的 `measuredGroups` 核对换行。未显示的组需要先进入对应页面。助手的握柄、关闭、历史和输入区由原生面板持有。
