package com.longzhousz.ami.core.experience

/** Each leaf keeps the same shell visibility gate and native action as its original control. */
internal enum class PlayerLeaf(
    val type: String,
    val shellControl: String,
    val suffix: String,
    val label: String,
) {
    Title("track_title", "player_title", "title", "歌名"),
    Artist("track_artist", "player_title", "artist", "歌手"),
    Timeline("seek_bar", "player_timeline", "progress", "播放进度与跳转"),
    Previous("previous_track", "player_previous", "previous", "上一首"),
    Play("play_pause", "player_play", "play", "播放或暂停"),
    Next("next_track", "player_next", "next", "下一首"),
    Favorite("favorite_toggle", "player_favorite", "favorite", "喜欢或取消喜欢"),
    Queue("queue_open", "player_queue", "queue", "打开播放队列"),
    Mode("play_mode", "player_mode", "mode", "播放模式"),
    LyricsJump("lyrics_jump", "player_lyrics_toggle", "lyricsJump", "查看歌词"),
    Translation("translation_toggle", "player_translation", "translation", "译文与译文来源"),
    ;

    companion object {
        private val byType = entries.associateBy(PlayerLeaf::type)

        fun of(type: String): PlayerLeaf? = byType[type]
    }
}

internal val nativePlayerSelectionLeaves = setOf(PlayerLeaf.Previous, PlayerLeaf.Play, PlayerLeaf.Next, PlayerLeaf.Favorite)

internal val playerLeafComponents =
    PlayerLeaf.entries.map { leaf ->
        ExperienceCatalog.ComponentType(
            leaf.type,
            leaf.label,
            setOf(ExperiencePage.PLAYER),
            properties =
                if (leaf == PlayerLeaf.Title || leaf == PlayerLeaf.Artist) {
                    mapOf("emphasis" to ExperienceCatalog.Property("文字强调", "default", listOf("quiet", "default", "strong")))
                } else {
                    emptyMap()
                },
            reads = listOf("current_track"),
        )
    }

internal fun ExperienceLayout.showsPlayerLeaf(component: ExperienceComponent): Boolean {
    val leaf = PlayerLeaf.of(component.type) ?: return true
    return hasControl(leaf.shellControl) && (leaf.shellControl !in PlayerTransportTypes || hasControl("player_transport"))
}

/** Use the original component's id for the enclosing column, including when it was itself nested. */
internal fun expandedPlayerControls(
    component: ExperienceComponent,
    layout: ExperienceLayout,
    occupiedIds: Set<String> = emptySet(),
): List<ExperienceComponent> {
    val allocated = occupiedIds.toMutableSet()

    fun childId(suffix: String) = allocated.allocatePlayerId("${component.id.take(39 - suffix.length)}.$suffix")

    val shellOrder = (layout.shell + experienceControlDefaults).map(ExperienceComponent::type).distinct()
    val byShell = PlayerLeaf.entries.groupBy(PlayerLeaf::shellControl)
    val sections =
        shellOrder
            .mapNotNull { type ->
                when (type) {
                    "player_title", "player_favorite" -> "track"
                    "player_timeline" -> "timeline"
                    "player_transport" -> "transport"
                    "player_translation", "player_lyrics_toggle" -> "tools"
                    else -> null
                }
            }.distinct()
    return buildList {
        fun leaf(
            item: PlayerLeaf,
            parent: String,
        ) {
            add(ExperienceComponent(childId(item.suffix), item.type, parentId = parent))
        }

        fun group(
            suffix: String,
            type: String,
            gap: String,
            align: String,
            parent: String,
        ): String {
            val id = childId(suffix)
            add(ExperienceComponent(id, type, mapOf("gap" to gap, "align" to align), parentId = parent))
            return id
        }

        add(ExperienceComponent(component.id, "column", mapOf("gap" to "regular"), parentId = component.parentId))
        for (section in sections) {
            when (section) {
                "track" -> {
                    val track = group("track", "row", "compact", "start", component.id)
                    for (type in shellOrder) {
                        when (type) {
                            "player_title" -> {
                                val heading = group("heading", "column", "tight", "start", track)
                                leaf(PlayerLeaf.Title, heading)
                                leaf(PlayerLeaf.Artist, heading)
                            }

                            "player_favorite" -> {
                                leaf(PlayerLeaf.Favorite, track)
                            }
                        }
                    }
                }

                "timeline" -> {
                    leaf(PlayerLeaf.Timeline, component.id)
                }

                "transport", "tools" -> {
                    val row = group(section, "row", "compact", "center", component.id)
                    val controls = if (section == "transport") PlayerTransportTypes else setOf("player_translation", "player_lyrics_toggle")
                    shellOrder.filter { it in controls }.forEach { type -> byShell.getValue(type).forEach { leaf(it, row) } }
                }
            }
        }
    }
}

internal val playerExperienceSamples: Map<String, List<ExperienceComponent>> =
    mapOf(
        "commute" to
            listOf(
                ExperienceComponent("cover", "cover", mapOf("size" to "large")),
                ExperienceComponent("heading", "column", mapOf("gap" to "tight")),
                ExperienceComponent("title", PlayerLeaf.Title.type, parentId = "heading"),
                ExperienceComponent("artist", PlayerLeaf.Artist.type, parentId = "heading"),
                ExperienceComponent("progress", PlayerLeaf.Timeline.type),
                ExperienceComponent("transport", "row", mapOf("align" to "center", "gap" to "compact")),
                ExperienceComponent("previous", PlayerLeaf.Previous.type, parentId = "transport"),
                ExperienceComponent("play", PlayerLeaf.Play.type, parentId = "transport"),
                ExperienceComponent("next", PlayerLeaf.Next.type, parentId = "transport"),
                ExperienceComponent("favorite", PlayerLeaf.Favorite.type, parentId = "transport"),
            ),
        "lyrics_first" to
            listOf(
                ExperienceComponent("cover", "cover", mapOf("size" to "small")),
                ExperienceComponent("heading", "row", mapOf("align" to "center", "gap" to "compact")),
                ExperienceComponent("title", PlayerLeaf.Title.type, parentId = "heading"),
                ExperienceComponent("artist", PlayerLeaf.Artist.type, mapOf("emphasis" to "quiet"), parentId = "heading"),
                ExperienceComponent("lyrics", "lyrics"),
                ExperienceComponent("play", PlayerLeaf.Play.type),
                ExperienceComponent("progress", PlayerLeaf.Timeline.type),
            ),
    )

internal fun defaultPlayerExperienceComponents(lyricsVisible: Boolean): List<ExperienceComponent> =
    buildList {
        add(ExperienceComponent(id = "cover", type = "cover", properties = mapOf("size" to if (lyricsVisible) "small" else "large")))
        if (lyricsVisible) add(ExperienceComponent(id = "lyrics", type = "lyrics"))
        add(ExperienceComponent(id = "controls", type = "play_controls"))
    }

private fun MutableSet<String>.allocatePlayerId(base: String): String {
    if (add(base)) return base
    var number = 1
    while (true) {
        val suffix = "_${number++}"
        val candidate = base.take(40 - suffix.length) + suffix
        if (add(candidate)) return candidate
    }
}

/** An older named layout may already use a stock id on another page. Keep those existing instances intact. */
internal fun ExperienceLayout.playerStockIds(stock: List<ExperienceComponent>): List<ExperienceComponent> {
    val occupied = componentIdsOutside(this, ExperiencePage.PLAYER)
    return if (stock.none { it.id in occupied }) stock else stock.map { it.copy(id = occupied.allocatePlayerId(it.id)) }
}

internal fun ExperienceLayout.nativePlayerLeaf(leaf: PlayerLeaf): ExperienceComponent? {
    if (leaf !in nativePlayerSelectionLeaves || ExperiencePage.PLAYER in pages || !showsPageContent(ExperiencePage.PLAYER) || !hasControl(leaf.shellControl)) return null
    val stock = playerStockIds(defaultPlayerExperienceComponents(false))
    val controls = stock.single { it.type == "play_controls" }
    val occupied = componentIdsOutside(this, ExperiencePage.PLAYER)
    stock.mapTo(occupied, ExperienceComponent::id)
    return expandedPlayerControls(controls, this, occupied).firstOrNull { it.type == leaf.type && showsPlayerLeaf(it) }
}
