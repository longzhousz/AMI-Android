package com.longzhousz.ami.data

import com.longzhousz.ami.OnlinePlaySubmission
import com.longzhousz.ami.core.CloudTrack
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicCommit
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearch
import com.longzhousz.ami.core.harness.MusicSearchPage
import com.longzhousz.ami.core.harness.MusicSelection

internal const val NETEASE_HARNESS_SOURCE = "netease"

internal fun neteaseHarnessProvider(
    cloud: CloudMusic,
    submit: (OnlineQueueSelection, Long) -> OnlinePlaySubmission,
): HarnessProvider {
    val provider = NeteaseMusicOperations(cloud, submit)
    return HarnessProvider(
        NETEASE_HARNESS_SOURCE,
        "网易云",
        listOf(
            HarnessOperation(
                MusicOperations.Search,
                available = { cloud.isAgentAccountCurrent(it.account) || (it.caller == HarnessCaller.Bridge && !cloud.direct) },
                handler = provider::search,
            ),
            HarnessOperation(
                MusicOperations.PreparePlay,
                available = { cloud.isAgentAccountCurrent(it.account) },
                handler = provider::preparePlay,
            ),
        ),
    )
}

internal fun CloudTrack.harnessCandidate(account: Long) =
    MusicCandidate(
        HarnessObject(NETEASE_HARNESS_SOURCE, MusicOperations.TRACK_TYPE, id, account),
        title,
        artist,
        album,
        available,
        native = this,
    )

private class NeteaseMusicOperations(
    private val cloud: CloudMusic,
    private val submit: (OnlineQueueSelection, Long) -> OnlinePlaySubmission,
) {
    suspend fun search(
        context: HarnessContext,
        request: MusicSearch,
    ): HarnessResult<MusicSearchPage> =
        try {
            val page =
                if (cloud.direct) {
                    cloud.searchForAgent(request.query, request.offset, context.account)
                } else {
                    cloud.search(request.query, request.offset)
                }
            val bridge = context.caller == HarnessCaller.Bridge
            val tracks =
                if (bridge) {
                    page.tracks
                } else {
                    page.tracks
                        .asSequence()
                        .distinctBy { it.id }
                        .take(request.limit)
                        .toList()
                }
            HarnessResult.Complete(
                MusicSearchPage(tracks.map { it.harnessCandidate(context.account) }, page.nextOffset, page.more, native = page.takeIf { bridge }),
            )
        } catch (_: StaleOnlineAccount) {
            HarnessResult.Failed("online_stale_account")
        } catch (_: NeteaseLoginExpired) {
            HarnessResult.Failed("online_login_required")
        }

    suspend fun preparePlay(
        context: HarnessContext,
        selection: MusicSelection,
    ): HarnessResult<MusicCommit> {
        return try {
            cloud.requireAgentAccount(context.account)
            if (selection.tracks.getOrNull(selection.index)?.available != true) return HarnessResult.Failed("online_track_unavailable")
            val tracks =
                selection.tracks.map { candidate ->
                    (candidate.native as? CloudTrack)?.takeIf { it.id == candidate.target.id }
                        ?: return HarnessResult.Failed("online_track_unavailable")
                }
            val track = tracks.getOrNull(selection.index) ?: return HarnessResult.Failed("online_invalid_number")
            if (!cloud.verifyAgentTrack(track, context.account)) return HarnessResult.Failed("online_track_unavailable")
            val queue = cloud.preparePlayback(tracks, selection.index, session = context.account)
            HarnessResult.Complete(MusicCommit { submitPlay(queue, context.account) })
        } catch (_: StaleOnlineAccount) {
            HarnessResult.Failed("online_stale_account")
        } catch (_: NeteaseLoginExpired) {
            HarnessResult.Failed("online_login_required")
        } catch (_: IllegalArgumentException) {
            HarnessResult.Failed("online_track_unavailable")
        }
    }

    private fun submitPlay(
        selection: OnlineQueueSelection,
        session: Long,
    ): HarnessResult<Unit> =
        try {
            cloud.withAgentAccount(session) {
                val submission = submit(selection, session)
                if (submission == OnlinePlaySubmission.Submitted) HarnessResult.Submitted(Unit) else HarnessResult.Failed(submission.code)
            }
        } catch (_: StaleOnlineAccount) {
            HarnessResult.Failed("online_stale_account")
        } catch (_: NeteaseLoginExpired) {
            HarnessResult.Failed("online_login_required")
        }
}
