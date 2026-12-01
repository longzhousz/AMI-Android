package com.longzhousz.ami.core.experience

internal val groupPages = setOf(ExperiencePage.LIBRARY, ExperiencePage.PLAYER, ExperiencePage.ASSISTANT)

internal fun String.canNestOn(page: ExperiencePage): Boolean = page in groupPages && this != "album_shelf"

private val groupProperties =
    mapOf(
        "gap" to ExperienceCatalog.Property("相邻成员或换行间距，依次为 4、8、12、16、24 dp。", ExperienceSpacing.Regular.id, ExperienceSpacing.groupOptions),
        "sectionGap" to ExperienceCatalog.Property("两个相邻子组之间的间距。继承组内间距，或选择 16、24、32 dp。", "inherit", ExperienceSpacing.sectionOptions),
        "surface" to ExperienceCatalog.Property("组背景角色。嵌套玻璃共享采样；card 保留原实色卡片。", ExperienceSurfaceRole.Plain.id, ExperienceSurfaceRole.options),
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
