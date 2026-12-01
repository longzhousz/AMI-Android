package com.longzhousz.ami.core.experience

/** The same native view modes supply the edit baseline while a page is on or off screen. */
internal data class ExperiencePageDefaults(
    val localAlbumShelf: Boolean = false,
    val lyricsVisible: Boolean = false,
    val favoriteSource: String? = null,
) {
    fun stock(
        page: ExperiencePage,
        layout: ExperienceLayout,
    ): List<ExperienceComponent> =
        when (page) {
            ExperiencePage.LIBRARY -> {
                listOf(
                    if (localAlbumShelf) {
                        ExperienceComponent("albums", "album_shelf", mapOf("source" to "local", "cover" to "compact"))
                    } else {
                        ExperienceComponent("library", "native_library")
                    },
                )
            }

            ExperiencePage.PLAYER -> {
                defaultPlayerExperienceComponents(layout.hasControl("player_lyrics") && (lyricsVisible || !layout.hasControl("player_cover")))
            }

            ExperiencePage.ASSISTANT -> {
                assistantLayoutDefaults
            }

            ExperiencePage.SHELL -> {
                layout.shell
            }

            else -> {
                layout.stockSurfaceComponents(page)
            }
        }
}
