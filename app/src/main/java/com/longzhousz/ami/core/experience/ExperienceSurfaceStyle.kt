package com.longzhousz.ami.core.experience

/** Stable property values shared by the native renderer and experience editors. */
internal enum class ExperienceSurfaceRole(
    val id: String,
) {
    Plain("plain"),
    Floating("floating"),
    Group("group"),
    Panel("panel"),
    Solid("solid"),
    ;

    companion object {
        val options = entries.map { it.id } + "card"

        fun fromId(id: String?): ExperienceSurfaceRole = if (id == "card") Solid else entries.firstOrNull { it.id == id } ?: Plain
    }
}

internal enum class ExperienceSpacing(
    val id: String,
    val groupDp: Int,
    val sectionDp: Int,
) {
    Compact("compact", 8, 16),
    Regular("regular", 12, 24),
    Spacious("spacious", 16, 32),
    ;

    companion object {
        val groupOptions = listOf("tight") + entries.map { it.id } + "section"
        val sectionOptions = listOf("inherit") + entries.map { it.id }

        fun groupGap(id: String?): Int =
            when (id) {
                "tight" -> 4
                "section" -> Regular.sectionDp
                else -> entries.firstOrNull { it.id == id }?.groupDp ?: Regular.groupDp
            }

        fun sectionGap(
            id: String?,
            groupGap: Int,
        ): Int = entries.firstOrNull { it.id == id }?.sectionDp ?: groupGap
    }
}

internal data class ExperienceGroupStyle(
    val gapDp: Int,
    val sectionGapDp: Int,
    val surface: ExperienceSurfaceRole,
)

internal val ExperienceComponent.groupStyle: ExperienceGroupStyle
    get() {
        val gap = ExperienceSpacing.groupGap(properties["gap"])
        return ExperienceGroupStyle(
            gap,
            ExperienceSpacing.sectionGap(properties["sectionGap"], gap),
            ExperienceSurfaceRole.fromId(properties["surface"]),
        )
    }
