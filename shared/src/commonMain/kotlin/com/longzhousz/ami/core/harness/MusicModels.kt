package com.longzhousz.ami.core.harness

data class HarnessObject(
    val providerId: String,
    val type: String,
    val id: String,
    val account: Long,
)

data class MusicCandidate(
    val target: HarnessObject,
    val title: String,
    val artist: String,
    val album: String,
    val available: Boolean,
    val native: Any? = null,
)

data class PlaylistSummary(
    val id: String,
    val name: String,
    val count: Int,
)

data class PlaylistDetails(
    val playlist: PlaylistSummary,
    val tracks: List<MusicCandidate>,
    val trackIds: List<String> = tracks.map { it.target.id },
)

sealed interface PlaylistChange {
    data class Create(
        val name: String,
    ) : PlaylistChange

    sealed interface Existing : PlaylistChange {
        val id: String
    }

    data class Rename(
        override val id: String,
        val name: String,
    ) : Existing

    data class Add(
        override val id: String,
        val trackId: String,
    ) : Existing

    data class Remove(
        override val id: String,
        val trackId: String,
    ) : Existing

    data class Reorder(
        override val id: String,
        val trackIds: List<String>,
        val expectedCurrentTrackIds: List<String>? = null,
    ) : Existing

    data class Delete(
        override val id: String,
        val expected: PlaylistSummary? = null,
    ) : Existing
}
