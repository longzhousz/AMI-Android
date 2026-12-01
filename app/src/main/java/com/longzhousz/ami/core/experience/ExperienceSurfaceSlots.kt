package com.longzhousz.ami.core.experience

/** Each slot represents one region in the host's virtualized list, toolbar or reusable row template. */
internal val nativeSlotPages =
    setOf(ExperiencePage.FAVORITES, ExperiencePage.ALBUM, ExperiencePage.SETTINGS, ExperiencePage.QUEUE, ExperiencePage.TRACK_ROW, ExperiencePage.LISTENING, ExperiencePage.SEARCH)

private val slotNames =
    mapOf(
        ExperiencePage.ALBUM to
            mapOf("collection_heading" to "专辑或歌单标题", "collection_artwork" to "专辑或歌单封面", "collection_summary" to "艺人及曲目信息", "collection_songs" to "专辑或歌单的歌曲列表"),
        ExperiencePage.FAVORITES to
            mapOf("favorite_artwork" to "当前来源的喜欢封面墙", "favorite_heading" to "喜欢的来源标题", "favorite_songs" to "喜欢的歌曲列表"),
        ExperiencePage.TRACK_ROW to
            mapOf("row_leading" to "封面或队列序号", "row_heading" to "歌曲标题和艺人", "row_duration" to "歌曲时长", "row_actions" to "收藏或本地歌曲菜单"),
        ExperiencePage.SEARCH to mapOf("search_matches" to "当前搜索结果列表或网格", "search_count" to "当前已加载的结果数"),
        ExperiencePage.QUEUE to
            mapOf("queue_heading" to "队列标题及歌曲数", "queue_songs" to "虚拟化播放队列"),
        ExperiencePage.LISTENING to
            mapOf(
                "report_overview" to "聆听概览",
                "report_trend" to "音乐时长趋势",
                "report_calendar" to "听歌日历",
                "report_songs" to "歌曲排行",
                "report_artists" to "艺人排行",
                "report_albums" to "专辑排行",
                "report_hours" to "时段分布",
                "report_discovery" to "新歌占比",
                "report_insight" to "聆听洞察",
            ),
        ExperiencePage.SETTINGS to
            mapOf(
                "section_account" to "账号",
                "section_assistant" to "助手设置",
                "section_listening" to "我的聆听",
                "section_lyrics" to "歌词",
                "section_appearance" to "外观",
                "section_local" to "本地音乐",
                "section_storage" to "存储与备份",
                "section_more" to "更新与更多",
            ),
    )

internal val surfaceComponentTypes =
    slotNames.flatMap { (page, slots) ->
        slots.map { (type, label) ->
            val properties =
                when (type) {
                    "collection_artwork" -> mapOf("size" to ExperienceCatalog.Property("封面大小", "medium", listOf("small", "medium", "large")))
                    "favorite_artwork" -> mapOf("scope" to ExperienceCatalog.Property("封面墙适用的喜欢来源", "netease", listOf("local", "netease", "all")))
                    "row_heading" -> mapOf("artist" to ExperienceCatalog.Property("艺人显示", "visible", listOf("visible", "hidden")))
                    else -> emptyMap()
                }
            ExperienceCatalog.ComponentType(type, label, setOf(page), properties)
        }
    } + ExperienceCatalog.ComponentType("shelf_filter", "按专辑名或艺人筛选本页所有专辑架。", setOf(ExperiencePage.LIBRARY))

private val stockSlots =
    slotNames.mapValues { (_, slots) ->
        slots.keys.filterNot { it == "search_count" }.map { type ->
            if (type == "favorite_artwork") ExperienceComponent(type, type, mapOf("scope" to "netease")) else ExperienceComponent(type, type)
        }
    }

internal fun defaultSurfaceComponents(page: ExperiencePage): List<ExperienceComponent> = stockSlots[page].orEmpty()

internal fun showsFavoriteSlot(
    component: ExperienceComponent,
    source: String?,
): Boolean {
    if (component.type != "favorite_artwork" || source == null) return true
    val scope = component.properties["scope"] ?: "netease"
    return scope == "all" || scope == source
}

internal fun ExperienceLayout.showsSurfaceSlot(
    page: ExperiencePage,
    component: ExperienceComponent,
): Boolean =
    when (component.type) {
        "collection_artwork" -> hasControl("album_cover")
        "collection_heading", "collection_summary" -> hasControl("album_metadata")
        "collection_songs" -> hasControl("album_content")
        "favorite_artwork" -> hasControl("favorites_artwork") && listOf("local", "netease").any { showsSource(it) && showsFavoriteSlot(component, it) }
        "favorite_heading", "favorite_songs" -> hasControl("favorites_content")
        "section_local" -> showsSource("local") && hasControl("settings_local")
        "section_assistant" -> hasControl("settings_content")
        else -> page != ExperiencePage.SETTINGS || component.type !in slotNames[page].orEmpty() || hasControl("settings_" + component.type.removePrefix("section_"))
    }

internal fun ExperienceLayout.stockSurfaceComponents(page: ExperiencePage): List<ExperienceComponent> {
    val defaults = defaultSurfaceComponents(page)
    if (page != ExperiencePage.SETTINGS) return defaults
    val slots = defaults.associateBy(ExperienceComponent::type)
    val entries = shell.mapNotNull { slots[it.type.replaceFirst("settings_", "section_")] }.toMutableList()
    entries.add(entries.indexOfFirst { it.type == "section_account" } + 1, slots.getValue("section_assistant"))
    return entries
}

private val nativeCatalog by lazy { ExperienceCatalog() }

internal fun ExperienceLayout.surfaceSlots(
    page: ExperiencePage,
    favoriteSource: String? = null,
): List<ExperienceComponent> {
    if (favoriteSource != null && !showsSource(favoriteSource)) return emptyList()
    val saved = pages[page] ?: return stockSurfaceComponents(page).filter { showsSurfaceSlot(page, it) && showsFavoriteSlot(it, favoriteSource) }
    return saved.mapNotNull { component ->
        when {
            !nativeCatalog.isRenderable(page, component) -> component.copy(type = "unavailable")
            showsSurfaceSlot(page, component) && showsFavoriteSlot(component, favoriteSource) -> component
            else -> null
        }
    }
}

internal fun ExperienceLayout.showsSlot(
    page: ExperiencePage,
    type: String,
    favoriteSource: String? = null,
): Boolean = surfaceSlots(page, favoriteSource).any { it.type == type }

internal fun ExperienceLayout.searchSlots(active: Boolean = true): List<ExperienceComponent>? = if (active && ExperiencePage.SEARCH in pages) surfaceSlots(ExperiencePage.SEARCH) else null
