package com.longzhousz.ami.data

import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.PlaylistSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class AgentPlaylists(
    kernel: HarnessKernel,
    private val cloud: CloudMusic,
    private val bridge: AgentBridge,
) {
    private val playlists = PlaylistSession(kernel)

    fun describeDeletion(payload: JSONObject): String? {
        if (payload.length() != 2) return null
        val args = JSONObject(payload.toString()).put("operation", "delete")
        return playlists.deleteLabel(context("playlist.delete", args, null), args)
    }

    suspend fun execute(
        action: String,
        payload: JSONObject,
    ): AgentBridge.ActionResult {
        val descriptor =
            currentCoroutineContext()[AgentBridge.RequestDescriptor]
                ?: return AgentBridge.ActionResult(AgentProtocol.STATUS_BLOCKED)
        val args = JSONObject(payload.toString())
        if (action == "playlist.delete") {
            if (payload.has("operation")) return invalid()
            args.put("operation", "delete")
        } else if (args.opt("operation") == "delete") {
            return invalid()
        }
        val context = context(action, args, descriptor)
        val result =
            playlists.execute(context, args) { commit ->
                withContext(Dispatchers.Main.immediate) {
                    val receipt =
                        descriptor.commit(currentCoroutineContext()) {
                            when (val submitted = commit()) {
                                is HarnessResult.Submitted -> AgentBridge.ActionResult(data = JSONObject())
                                is HarnessResult.Failed -> AgentBridge.ActionResult(AgentProtocol.STATUS_FAILED, error = submitted.code)
                                else -> AgentBridge.ActionResult(AgentProtocol.STATUS_FAILED, error = HarnessFailure.UNAVAILABLE)
                            }
                        }
                    when (receipt.status) {
                        AgentProtocol.STATUS_SUCCESS -> HarnessResult.Submitted(Unit)
                        AgentProtocol.STATUS_CANCELLED -> HarnessResult.Failed(HarnessFailure.CANCELLED)
                        else -> HarnessResult.Failed(receipt.error ?: HarnessFailure.UNAVAILABLE)
                    }
                }
            }
        val settled = result.approval?.finish?.invoke(true) ?: result
        return when (settled.code) {
            "playlist_list", "playlist_read", "playlist_search", "playlist_saved", "playlist_deleted", "online_play_submitted" -> {
                AgentBridge.ActionResult(data = settled.data)
            }

            HarnessFailure.INVALID_ARGUMENTS, HarnessFailure.INVALID_NUMBER -> {
                invalid()
            }

            HarnessFailure.FORBIDDEN -> {
                AgentBridge.ActionResult(AgentProtocol.STATUS_BLOCKED)
            }

            HarnessFailure.CANCELLED -> {
                AgentBridge.ActionResult(AgentProtocol.STATUS_CANCELLED)
            }

            HarnessFailure.STALE_REFERENCE, HarnessFailure.STALE_CONTEXT -> {
                AgentBridge.ActionResult(AgentProtocol.STATUS_CONFLICT, error = settled.code)
            }

            else -> {
                AgentBridge.ActionResult(AgentProtocol.STATUS_FAILED, error = settled.code)
            }
        }
    }

    private fun context(
        action: String,
        args: JSONObject,
        request: AgentBridge.RequestDescriptor?,
    ): HarnessContext {
        val account = cloud.likes.value.session
        val session = bridge.playlistSessionId()
        return HarnessContext(
            HarnessCaller.Bridge,
            sessionId = session,
            account = account,
            isCurrent = { cloud.likes.value.session == account && session == bridge.playlistSessionId() && request?.authorized?.invoke() != false },
            allows = { source, _ -> source == args.opt("source") && bridge.permissionsGranted(action, args) },
            requestId = request?.requestId,
        )
    }

    private fun invalid() = AgentBridge.ActionResult(AgentProtocol.STATUS_INVALID, error = AgentProtocol.ERROR_INVALID_PAYLOAD)
}
