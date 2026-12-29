package com.longzhousz.ami

import android.text.format.Formatter
import com.longzhousz.ami.core.HandoffRequest
import com.longzhousz.ami.core.ListeningPeriod
import com.longzhousz.ami.core.ListeningScale
import com.longzhousz.ami.core.experience.hasOnlyExperienceFields
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.statsBrief
import com.longzhousz.ami.data.toStatsRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

internal const val SYSTEM_TOOL = "ami_system"

internal enum class ExperienceSystemDestination(
    val id: String,
) {
    Login("login"),
    Import("import"),
    BackupRestore("backup_restore"),
    Handoff("handoff"),
    Update("update"),
}

internal data class ExperienceSystemLaunch(
    val destination: ExperienceSystemDestination,
    val session: Long,
    val assistantVisit: Long,
    private val requestId: UUID = UUID.randomUUID(),
    val handoff: HandoffRequest? = null,
)

internal class ExperienceSystemTools(
    private val model: AmiViewModel,
) {
    private data class CleanupPreview(
        val id: String,
        val account: Long,
        val producedAt: Long,
        val plan: LibraryRepository.CleanupEstimate,
    ) {
        fun usable(account: Long): Boolean = this.account == account && System.nanoTime() - producedAt < CACHE_PREVIEW_TTL
    }

    private val app get() = model.getApplication<AmiApplication>()
    private val repository get() = model.repository
    private val requested = MutableStateFlow<ExperienceSystemLaunch?>(null)
    val navigation = requested.asStateFlow()
    private var preview: CleanupPreview? = null

    val tool =
        ExperienceChatTool(
            SYSTEM_TOOL,
            "操作 AMI 的歌词、统计、导入、缓存与系统页面。stats_week 查询本周；translate_current 处理本轮发出时的歌曲；" +
                "scan_library 重扫已授权目录；cancel_scan 停止扫描。cache_preview 预估本地孤立缓存，cache_apply 使用实际返回的 preview，等待用户确认。" +
                "open_native 带 destination，分别打开设置中的账号页 login、导入授权 import、选择备份 backup_restore 、接力播放 handoff 或安装更新入口 update。接力只能打开本机窗口，不读取接力码，不自动播放。" +
                "只按本轮明确意图执行；文件选择和登录由用户完成。",
            JSONObject()
                .put("type", "object")
                .put(
                    "properties",
                    JSONObject()
                        .put("operation", enumSchema("stats_week", "translate_current", "scan_library", "cancel_scan", "cache_preview", "cache_apply", "open_native"))
                        .put("destination", enumSchema(*ExperienceSystemDestination.entries.map { it.id }.toTypedArray()))
                        .put("preview", JSONObject().put("type", "string")),
                ).put("required", JSONArray(listOf("operation")))
                .put("additionalProperties", false),
            mutation = true,
            cancellable = true,
        )

    fun consumeNavigation(request: ExperienceSystemLaunch): Boolean = requested.compareAndSet(request, null) && model.cloud.likes.value.session == request.session

    suspend fun execute(
        arguments: JSONObject,
        origin: ExperienceChatContext,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        if (!current()) return ExperienceChatReceipt("stale_page")
        val action = arguments.opt("operation") as? String ?: return invalid()
        if (!arguments.hasOnlyExperienceFields("operation", "destination", "preview")) return invalid()
        if (arguments.length() != if (action == "cache_apply" || action == "open_native") 2 else 1) return invalid()
        return when (action) {
            "stats_week" -> {
                weeklyStats(current)
            }

            "translate_current" -> {
                translateCurrent(origin, current)
            }

            "scan_library" -> {
                scan(current)
            }

            "cancel_scan" -> {
                repository.cancelScan()
                ExperienceChatReceipt("system_scan_cancelled")
            }

            "cache_preview" -> {
                estimate(origin, current)
            }

            "cache_apply" -> {
                approveCleanup(arguments.opt("preview") as? String, origin, current)
            }

            "open_native" -> {
                openNative(arguments.opt("destination") as? String, origin)
            }

            else -> {
                invalid()
            }
        }
    }

    /** A direct question stays on device. Keep this typed path out of the model's tool payloads. */
    suspend fun listeningBrief(
        question: ListeningQuestion,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        if (!current()) return ExperienceChatReceipt("stale_page")
        val result = model.library.agentActions.execute("stats.report", question.toStatsRequest())
        if (!current()) return ExperienceChatReceipt("stale_page")
        val data = result.data ?: return ExperienceChatReceipt("system_action_failed")
        return ExperienceChatReceipt("system_stats_ready", listening = data.statsBrief(question))
    }

    private suspend fun weeklyStats(current: () -> Boolean): ExperienceChatReceipt {
        val period = ListeningPeriod(ListeningScale.WEEK, LocalDate.now())
        val result =
            model.library.agentActions
                .execute("stats.report", JSONObject().put("scale", period.scale.name).put("anchor", period.anchor.toString()))
        if (!current()) return ExperienceChatReceipt("stale_page")
        val data = result.data ?: return ExperienceChatReceipt("system_action_failed")
        data.put("start", period.start.toString()).put("endExclusive", period.end.toString())
        return ExperienceChatReceipt("system_stats_ready", data)
    }

    private suspend fun translateCurrent(
        origin: ExperienceChatContext,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        if (model.player.mediaRevision != origin.playbackRevision) return ExperienceChatReceipt("stale_song")
        val song = model.findSong(model.player.state.value.id) ?: return ExperienceChatReceipt("no_current_song")
        val lines = model.playback.translateForAssistant(song)
        if (model.player.mediaRevision != origin.playbackRevision) return ExperienceChatReceipt("stale_song")
        if (!current()) return ExperienceChatReceipt("stale_page")
        return ExperienceChatReceipt("system_translation_ready", JSONObject().put("lines", lines.size))
    }

    private suspend fun scan(current: () -> Boolean): ExperienceChatReceipt {
        val hasAccess =
            withContext(Dispatchers.IO) {
                val configured = repository.roots() + repository.lyricRoots()
                app.contentResolver.persistedUriPermissions.any { it.isReadPermission && it.uri.toString() in configured }
            }
        if (!current()) return ExperienceChatReceipt("stale_page")
        if (!hasAccess) return ExperienceChatReceipt("system_no_authorized_folders")
        if (repository.importState.value.running) return ExperienceChatReceipt("system_scan_busy")
        model.library.agentActions.execute("library.scan", JSONObject())
        return ExperienceChatReceipt("system_scan_submitted")
    }

    private suspend fun estimate(
        origin: ExperienceChatContext,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        val value = repository.estimateCleanup()
        if (!current()) return ExperienceChatReceipt("stale_page")
        val ticket = CleanupPreview(UUID.randomUUID().toString(), origin.accountSession, System.nanoTime(), value)
        preview = ticket
        return ExperienceChatReceipt(
            "system_cache_preview",
            JSONObject()
                .put("preview", ticket.id)
                .put("bytes", value.info.bytes)
                .put("files", value.info.files)
                .put("reclaimableBytes", value.info.reclaimable)
                .put("reclaimableFiles", value.eligibleFiles),
            detail = app.getString(R.string.assistant_cache_estimate, value.eligibleFiles, Formatter.formatShortFileSize(app, value.info.reclaimable)),
        )
    }

    private fun approveCleanup(
        id: String?,
        origin: ExperienceChatContext,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        if (id == null) return invalid()
        val ticket = preview?.takeIf { it.id == id && it.usable(origin.accountSession) } ?: return ExperienceChatReceipt("system_cache_stale")
        if (ticket.plan.eligibleFiles == 0) return ExperienceChatReceipt("system_cache_empty")
        val label =
            app.getString(
                R.string.assistant_confirm_local_cache,
                ticket.plan.eligibleFiles,
                Formatter.formatShortFileSize(app, ticket.plan.info.reclaimable),
            )
        return ExperienceChatReceipt(
            "system_cache_confirm",
            confirmation =
                ExperienceApproval(label) { approved ->
                    if (!approved) {
                        if (preview === ticket) preview = null
                        return@ExperienceApproval ExperienceChatReceipt("cancelled")
                    }
                    cleanup(ticket, current)
                },
        )
    }

    private suspend fun cleanup(
        ticket: CleanupPreview,
        current: () -> Boolean,
    ): ExperienceChatReceipt {
        if (!current() || preview !== ticket || !ticket.usable(model.cloud.likes.value.session)) return ExperienceChatReceipt("system_cache_stale")
        preview = null
        currentCoroutineContext().ensureActive()
        val freed =
            repository.cleanEstimatedCache(ticket.plan) { ticket.usable(model.cloud.likes.value.session) }
                ?: return ExperienceChatReceipt("system_cache_stale")
        return ExperienceChatReceipt(
            "system_cache_complete",
            JSONObject().put("freedBytes", freed),
            detail = app.getString(R.string.assistant_cache_freed, Formatter.formatShortFileSize(app, freed)),
        )
    }

    private fun openNative(
        target: String?,
        origin: ExperienceChatContext,
    ): ExperienceChatReceipt {
        val destination = ExperienceSystemDestination.entries.firstOrNull { it.id == target } ?: return invalid()
        if (destination == ExperienceSystemDestination.Login && !model.cloud.direct) return ExperienceChatReceipt("system_navigation_unavailable")
        if (destination == ExperienceSystemDestination.BackupRestore && (model.library.backupBusy.value || repository.importState.value.running)) {
            return ExperienceChatReceipt("system_navigation_unavailable")
        }
        requested.value = ExperienceSystemLaunch(destination, origin.accountSession, origin.assistantVisit, handoff = origin.handoff)
        return ExperienceChatReceipt(
            "system_navigation_requested",
            JSONObject().put("destination", destination.id),
            detail = if (destination == ExperienceSystemDestination.Login) app.getString(R.string.experience_system_login_settings) else "",
        )
    }

    private fun invalid() = ExperienceChatReceipt("invalid_arguments")

    private companion object {
        const val CACHE_PREVIEW_TTL = 15 * 60 * 1_000_000_000L
    }
}

private fun enumSchema(vararg choices: String) = JSONObject().put("type", "string").put("enum", JSONArray(choices.toList()))
