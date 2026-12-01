package com.longzhousz.ami.core.experience

internal val groupPages = setOf(ExperiencePage.LIBRARY, ExperiencePage.PLAYER, ExperiencePage.ASSISTANT)

internal fun String.canNestOn(page: ExperiencePage): Boolean = page in groupPages && this != "album_shelf"

private val groupProperties =
    mapOf(
        "gap" to ExperienceCatalog.Property("同组相邻成员的间距，依次为 4、8、12、24 dp。", "regular", listOf("tight", "compact", "regular", "section")),
        "surface" to ExperienceCatalog.Property("组背景，卡片在嵌套时共享外层表面。", "plain", listOf("plain", "card")),
        "align" to ExperienceCatalog.Property("组内成员对齐位置。", "start", listOf("start", "center", "end")),
    )

internal val groupComponents =
    listOf(
        ExperienceCatalog.ComponentType("row", "横向排列；可用宽度不足时按阅读顺序换行。", groupPages, properties = groupProperties),
        ExperienceCatalog.ComponentType("column", "纵向排列成员。", groupPages, properties = groupProperties),
    )

/** Sibling order is the order of occurrence in the document. A disconnected cycle has no root. */
internal fun List<ExperienceComponent>.inTreeOrder(): List<ExperienceComponent>? {
    if (none { it.parentId != null }) return this
    val children = groupBy(ExperienceComponent::parentId)
    val ordered = ArrayList<ExperienceComponent>(size)

    fun visit(
        parent: String?,
        depth: Int,
    ): Boolean {
        for (child in children[parent].orEmpty()) {
            if (depth > ExperienceLimits.DEPTH) return false
            ordered.add(child)
            if (!visit(child.id, depth + 1)) return false
        }
        return true
    }

    return ordered.takeIf { visit(null, 1) && it.size == size }
}
