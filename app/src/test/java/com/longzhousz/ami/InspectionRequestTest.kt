package com.longzhousz.ami

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class InspectionRequestTest {
    @Test fun protectExplicitInspectionWithoutTreatingEverySearchAsABanOnChanges() {
        for (input in listOf(
            "只查看列表",
            "只列出可用歌单",
            "先别动播放队列",
            "只帮我看看当前有哪些按钮",
            "分析一下，先不要修改布局",
            "只要说明，不要执行",
            "先不清空",
            "show my playlists without editing them",
            "Please don't change anything",
        )) {
            assertEquals(input, RequestedChanges.INSPECT, requestedChanges(input))
        }
        for (input in listOf("先预览一下，别保存", "只预览", "放大标题先不保存", "Preview only", "without saving")) {
            assertEquals(input, RequestedChanges.PREVIEW, requestedChanges(input))
        }
        for (input in listOf("帮我找到晨跑歌单，加入这首歌", "查一下歌名，然后加入收藏", "搜索晚风然后创建歌单", "先排半小时，不播放", "把刚才的预览保存", "移除队列第 1 首")) {
            assertEquals(input, RequestedChanges.NORMAL, requestedChanges(input))
        }
    }

    @Test fun strictBooleansAndExplicitReadOperationsAreRequired() {
        fun operation(value: String) = JSONObject().put("operation", value)
        for (scope in listOf(RequestedChanges.PREVIEW, RequestedChanges.INSPECT)) {
            assertFalse(scope.permits("edit_layout", JSONObject().put("preview", "true")))
            assertFalse(scope.permits("edit_layout", JSONObject().put("preview", false)))
            assertFalse(scope.permits("manage_experience", operation("save")))
            assertFalse(scope.permits(PLAYLIST_TOOL, operation("add")))
            assertFalse(scope.permits(SYSTEM_TOOL, operation("cache_apply")))
            assertFalse(scope.permits("future_change", operation("list")))
            assertTrue(scope.permits(PLAYLIST_TOOL, operation("list")))
            assertTrue(scope.permits(PLAYLIST_TOOL, operation("read")))
            assertTrue(scope.permits(SYSTEM_TOOL, operation("cache_preview")))
            assertTrue(scope.permits(SYSTEM_TOOL, operation("stats_week")))
        }
    }
}
