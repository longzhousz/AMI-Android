package com.longzhousz.ami.core.harness

import org.json.JSONArray

internal data class PlaylistSummary(
    val id: String,
    val name: String,
    val count: Int,
)

internal data class PlaylistDetails(
    val playlist: PlaylistSummary,
    val tracks: List<MusicCandidate>,
    val trackIds: List<String> = tracks.map { it.target.id },
)

internal sealed interface PlaylistChange {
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

internal interface PlaylistGateway {
    suspend fun list(context: HarnessContext): HarnessResult<List<PlaylistSummary>>

    suspend fun read(
        context: HarnessContext,
        id: String,
    ): HarnessResult<PlaylistDetails>

    suspend fun mutate(
        context: HarnessContext,
        change: PlaylistChange,
    ): HarnessResult<PlaylistSummary>

    suspend fun reconcile(
        context: HarnessContext,
        change: PlaylistChange,
    ): HarnessReconciliation<PlaylistSummary>
}

internal object PlaylistOperations {
    const val MAX_TRACKS = 1000
    val ListAll = HarnessKey<Unit, List<PlaylistSummary>>("playlist.list", HarnessEffect.Read)
    val Read = HarnessKey<String, PlaylistDetails>("playlist.read", HarnessEffect.Read) { _, _, id -> id.isNotBlank() }
    val Edit = key("playlist.edit", false)
    val Delete = key("playlist.delete", true)

    private fun key(
        name: String,
        confirm: Boolean,
    ) = HarnessKey<PlaylistChange, PlaylistSummary>(name, HarnessEffect.Write, requiresConfirmation = confirm) { _, _, change ->
        (change is PlaylistChange.Delete) == confirm && change.valid()
    }

    fun register(
        provider: HarnessProvider,
        gateway: PlaylistGateway,
        available: (HarnessContext) -> Boolean = { true },
    ): HarnessProvider {
        val policy =
            HarnessWritePolicy<PlaylistChange, PlaylistSummary>(
                target = { context, change ->
                    HarnessObject(provider.id, "playlist", (change as? PlaylistChange.Existing)?.id ?: "new", context.account)
                },
                fingerprint = PlaylistChange::fingerprint,
                reconcile = gateway::reconcile,
            )
        return provider.copy(
            operations =
                provider.operations +
                    listOf(
                        HarnessOperation(ListAll, available) { context, _ -> gateway.list(context) },
                        HarnessOperation(Read, available, handler = gateway::read),
                        HarnessOperation(Edit, available, policy, gateway::mutate),
                        HarnessOperation(Delete, available, policy, gateway::mutate),
                    ),
        )
    }
}

private fun PlaylistChange.valid(): Boolean {
    if (this is PlaylistChange.Existing && id.isBlank()) return false
    return when (this) {
        is PlaylistChange.Create -> {
            validName(name)
        }

        is PlaylistChange.Rename -> {
            validName(name)
        }

        is PlaylistChange.Add -> {
            trackId.isNotBlank()
        }

        is PlaylistChange.Remove -> {
            trackId.isNotBlank()
        }

        is PlaylistChange.Reorder -> {
            trackIds.size in 1..PlaylistOperations.MAX_TRACKS &&
                trackIds.none(String::isBlank) && trackIds.distinct().size == trackIds.size &&
                (
                    expectedCurrentTrackIds == null ||
                        (expectedCurrentTrackIds.size == trackIds.size && expectedCurrentTrackIds.toSet() == trackIds.toSet())
                )
        }

        is PlaylistChange.Delete -> {
            expected == null || expected.id == id
        }
    }
}

private fun validName(name: String) = name.length in 1..80 && name.isNotBlank() && name.none(Char::isISOControl)

internal fun PlaylistChange.fingerprint(): String =
    JSONArray()
        .apply {
            when (val change = this@fingerprint) {
                is PlaylistChange.Create -> {
                    put("create").put(change.name)
                }

                is PlaylistChange.Rename -> {
                    put("rename").put(change.id).put(change.name)
                }

                is PlaylistChange.Add -> {
                    put("add").put(change.id).put(change.trackId)
                }

                is PlaylistChange.Remove -> {
                    put("remove").put(change.id).put(change.trackId)
                }

                is PlaylistChange.Reorder -> {
                    put("reorder").put(change.id).put(JSONArray(change.trackIds))
                    change.expectedCurrentTrackIds?.let { put(JSONArray(it)) }
                }

                is PlaylistChange.Delete -> {
                    put("delete").put(change.id).put(change.expected?.name).put(change.expected?.count)
                }
            }
        }.toString()
