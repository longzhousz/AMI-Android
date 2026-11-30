---
name: edit-layout
description: 查看和修改 AMI 原生页面，给按钮绑定动作，预览并保存当前体验。
---

# 编辑布局

1. 用 `get_capabilities` 查询可选组件、来源和绑定，用 `inspect_page` 获取当前顺序、访问和修订号。当前组件以 `selectedInstanceId` 为准。
2. 用 `edit_layout` 成组编辑。添加重听按钮时绑定 `replay_current_line`。即时重听请求使用 `playback_action`，从现有播放位置定位当前行。
3. 用户想先看看时设 `preview: true`。用户决定保留时，用最新修订调用 `manage_experience` 的 `save`。未命名且用户没有提供名称时先询问。
4. 等到本机回执确认再汇报写入结果。预览回执确认本次界面草稿，`experience_saved` 确认保存。过期时重新读取，再根据用户当前请求操作。
