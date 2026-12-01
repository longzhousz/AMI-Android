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
}

internal enum class ExperienceSpacing(
    val id: String,
    val groupDp: Int,
    val sectionDp: Int,
) {
    Compact("compact", 8, 16),
    Regular("regular", 12, 24),
    Spacious("spacious", 16, 32),
}
