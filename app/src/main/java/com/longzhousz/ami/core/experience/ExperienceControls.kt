package com.longzhousz.ami.core.experience

internal const val EXPERIENCE_ASSISTANT = "ami_assistant"

internal val experienceControlNames =
    mapOf(
        EXPERIENCE_ASSISTANT to "AMI 助手",
        "source_switch" to "音乐来源切换",
        "library_search" to "个人曲库搜索",
        "favorites_search" to "我喜欢的搜索",
        "discover" to "发现音乐",
        "discover_search" to "发现音乐中的网络搜索",
        "discover_fm" to "发现音乐中的私人 FM",
        "discover_daily" to "发现音乐中的每日推荐",
        "library_mode" to "曲库专辑和歌曲视图切换",
        "library_playlists" to "本地歌单入口",
        "library_content" to "曲库内容",
        "library_import" to "导入音乐入口",
        "netease_login" to "网易云登录入口",
        "open_native_library" to "打开普通曲库",
        "return_to_custom_library" to "返回自定义曲库",
        "favorites_content" to "我喜欢的内容",
        "favorites_artwork" to "我喜欢的封面墙",
        "album_content" to "专辑详情内容",
        "album_back" to "专辑详情返回按钮",
        "album_cover" to "专辑详情封面",
        "album_metadata" to "专辑名称、艺人和曲目信息",
        "settings_content" to "设置内容",
        "settings_account" to "设置中的账号",
        "settings_listening" to "设置中的我的聆听",
        "settings_lyrics" to "设置中的歌词",
        "settings_local" to "设置中的本地音乐",
        "settings_storage" to "设置中的存储与备份",
        "settings_appearance" to "设置中的外观",
        "settings_more" to "设置中的更多",
        "bottom_navigation" to "底部导航",
        "navigation_library" to "底部导航的曲库",
        "navigation_favorites" to "底部导航的我喜欢",
        "navigation_settings" to "底部导航的设置",
        "mini_player" to "迷你播放器",
        "mini_progress" to "迷你播放器进度",
        "mini_play" to "迷你播放器播放暂停按钮",
        "mini_next" to "迷你播放器下一首",
        "player_close" to "播放页收起按钮",
        "player_more" to "播放页更多按钮",
        "player_quality" to "播放页音质按钮",
        "player_content" to "播放页内容",
        "player_title" to "播放页曲目信息",
        "player_cover" to "播放页封面",
        "player_lyrics" to "播放页歌词",
        "player_timeline" to "播放页进度条和时间",
        "player_transport" to "播放页播放控制区",
        "player_mode" to "播放页播放模式",
        "player_previous" to "播放页上一首",
        "player_play" to "播放页播放暂停按钮",
        "player_next" to "播放页下一首",
        "player_queue" to "播放页队列",
        "player_favorite" to "播放页收藏按钮",
        "player_translation" to "播放页译文按钮",
        "player_lyrics_toggle" to "播放页歌词切换按钮",
        "player_glow" to "播放页封面光晕",
    )

internal val experienceAssistantProperties =
    mapOf(
        "position" to
            ExperienceCatalog.Property(
                "助手在所有页面共用的位置。中文界面依次为右上、左上、右下、左下和顶部居中。",
                "top_end",
                listOf("top_end", "top_start", "bottom_end", "bottom_start", "toolbar"),
            ),
        "icon" to ExperienceCatalog.Property("助手图标", "spark", listOf("spark", "chat", "music")),
        "label" to ExperienceCatalog.Property("助手文案，空字符串只显示图标", "", allowEmpty = true),
    )

private val defaultAssistant =
    ExperienceComponent(
        EXPERIENCE_ASSISTANT,
        EXPERIENCE_ASSISTANT,
        experienceAssistantProperties.filterKeys { it != "label" }.mapValues { (_, property) -> property.default },
    )

internal val experienceControlDefaults: List<ExperienceComponent> =
    experienceControlNames.keys.map { type -> if (type == EXPERIENCE_ASSISTANT) defaultAssistant else ExperienceComponent(type, type) }

internal fun List<ExperienceComponent>.withRequiredAssistant(): List<ExperienceComponent> {
    val assistantIndex = indexOfFirst { it.id == EXPERIENCE_ASSISTANT && it.type == EXPERIENCE_ASSISTANT }
    val assistant = getOrNull(assistantIndex)
    val valid = assistant?.binding == null && assistant?.properties?.all { (key, value) -> experienceAssistantProperties[key]?.accepts(value) == true } == true
    return buildList {
        if (!valid) add(defaultAssistant)
        this@withRequiredAssistant.forEachIndexed { index, component ->
            if ((valid && index == assistantIndex) || (component.id != EXPERIENCE_ASSISTANT && component.type != EXPERIENCE_ASSISTANT)) add(component)
        }
    }
}
