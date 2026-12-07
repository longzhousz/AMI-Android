package com.longzhousz.ami.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import com.longzhousz.ami.core.harness.PlaylistSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

private val playlistEdits = setOf("create", "rename", "add", "remove", "reorder")
private const val PENDING_LIFETIME_MILLIS = 15 * 60_000L

/** Opt-in SAF inbox. Only explicitly shared JSON requests are read, never the audio library. */
class AgentBridge(
    private val repository: LibraryRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val context: Context get() = repository.context
    private val secret = SecretStore(context, "agent-bridge")
    private val lock = Mutex()
    private val workScope = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + kotlinx.coroutines.SupervisorJob())
    private val workers = mutableMapOf<String, Job>()
    private val inFlight = mutableMapOf<String, RequestDescriptor>()
    private val pending = mutableMapOf<String, PendingRequest>()
    private val resolvingPending = mutableSetOf<String>()
    private val pendingConfirmationState = MutableStateFlow<List<PendingConfirmation>>(emptyList())
    internal val pendingConfirmations = pendingConfirmationState.asStateFlow()
    private val requestSize = mutableMapOf<String, Long>()

    @Volatile private var playlistSession = UUID.randomUUID().toString()
    internal var playlistDeletionTarget: (JSONObject) -> PlaylistSession.DeletionTarget? = { null }

    data class ActionResult(
        val status: String = AgentProtocol.STATUS_SUCCESS,
        val data: JSONObject? = null,
        val error: String? = null,
    )

    internal class RequestDescriptor(
        val requestId: String,
        val action: String,
        val startedAt: Long,
        val bytes: Long,
        val authorized: () -> Boolean = { true },
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<RequestDescriptor>

        val cancellation = CompletableDeferred<Unit>()
        private var settled: ActionResult? = null
        private var execution: Job? = null

        @Synchronized fun register(job: Job) {
            execution = job
            if (settled != null) job.cancel()
        }

        @Synchronized fun cancel(): Boolean {
            if (settled != null) return false
            settled = ActionResult(AgentProtocol.STATUS_CANCELLED)
            cancellation.complete(Unit)
            execution?.cancel()
            return true
        }

        @Synchronized fun settle(result: ActionResult): ActionResult {
            if (settled == null) settled = result
            return settled!!
        }

        @Synchronized fun commit(
            caller: CoroutineContext,
            submit: () -> ActionResult,
        ): ActionResult {
            settled?.let { return it }
            caller.ensureActive()
            return submit().also { settled = it }
        }

        @Synchronized fun settledResult(): ActionResult? = settled
    }

    private data class PendingRequest(
        val action: String,
        val payload: JSONObject,
        val uri: Uri,
        val destination: Uri,
        val root: Uri,
        val createdAt: Long,
        val bytes: Long,
        val label: String?,
        val authorized: () -> Boolean,
    )

    private class Scan(
        val root: Uri,
        private val token: String,
        val playlistSession: String,
    ) {
        fun accepts(
            tokenFromRequest: String,
            currentSession: String,
        ): Boolean = token.isNotBlank() && currentSession == playlistSession && MessageDigest.isEqual(token.toByteArray(), tokenFromRequest.toByteArray())
    }

    data class RequestInfo(
        val requestId: String,
        val action: String,
        val state: String,
        val createdAt: Long,
        val bytes: Long,
        val label: String? = null,
    )

    internal data class PendingConfirmation(
        val requestId: String,
        val action: String,
        val label: String?,
    )

    fun newToken(): String =
        Base64
            .getUrlEncoder()
            .withoutPadding()
            .encodeToString(
                ByteArray(32).also {
                    SecureRandom().nextBytes(it)
                },
            ).also {
                secret.save(it)
                invalidatePlaylistSession()
            }

    internal fun invalidatePlaylistSession() {
        playlistSession = UUID.randomUUID().toString()
    }

    internal fun playlistSessionId() = playlistSession

    fun tokenConfigured(): Boolean = secret.read().orEmpty().isNotBlank()

    fun requestInfo(): List<RequestInfo> =
        synchronized(pending) {
            pending.filterKeys { it !in resolvingPending }.map { (id, request) ->
                RequestInfo(id, request.action, AgentProtocol.STATUS_REQUIRES_CONFIRMATION, request.createdAt, request.bytes, request.label)
            }
        }.let { info ->
            synchronized(inFlight) { info + inFlight.map { (id, request) -> RequestInfo(id, request.action, "running", request.startedAt, request.bytes) } }
        }

    /** Confirmation is user-triggered in the UI; only the request ID crosses that boundary. */
    suspend fun confirm(
        requestId: String,
        accept: Boolean,
        execute: suspend (String, JSONObject) -> ActionResult,
    ) {
        val request = claimPending(requestId) ?: return
        val completion = CompletableDeferred<Unit>()
        workScope.launch {
            try {
                val result =
                    when {
                        clock() - request.createdAt > PENDING_LIFETIME_MILLIS -> {
                            ActionResult(AgentProtocol.STATUS_TIMEOUT)
                        }

                        !request.authorized() || !hasPermissions(request.action, request.payload) -> {
                            ActionResult(AgentProtocol.STATUS_BLOCKED, error = AgentProtocol.ERROR_BLOCKED)
                        }

                        !accept -> {
                            ActionResult(AgentProtocol.STATUS_CANCELLED)
                        }

                        else -> {
                            executeSafely(request.action, request.payload, requestId, request.authorized, execute)
                        }
                    }
                finalize(request.root, requestId, request.action, request.uri, result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Unit
            } finally {
                finishPending(requestId, request)
                completion.complete(Unit)
            }
        }
        completion.await()
    }

    suspend fun process(execute: suspend (String, JSONObject) -> ActionResult) {
        if (!lock.tryLock()) return
        try {
            val root = repository.prefs.getString("bridgeFolder", null)?.let(Uri::parse) ?: return
            if (!repository.prefs.getBoolean("bridgeEnabled", false)) return
            val session = playlistSessionId()
            val secretValue =
                try {
                    secret.read().orEmpty()
                } catch (_: Exception) {
                    return
                }
            val scan = Scan(root, secretValue, session)
            val files =
                withContext(Dispatchers.IO) {
                    runCatching { files(root) }.getOrDefault(emptyList())
                }
            clearExpiredPending(root, files)
            for ((name, uri, size) in files.take(20)) {
                if (!name.endsWith(".request.json") || size > 32768) continue
                handleRequest(scan, uri, size, execute)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A revoked provider or damaged token store must never affect music playback.
        } finally {
            lock.unlock()
        }
    }

    private suspend fun handleRequest(
        scan: Scan,
        uri: Uri,
        size: Long,
        execute: suspend (String, JSONObject) -> ActionResult,
    ) {
        val request = readRequest(uri) ?: return
        val id = request.optString("request_id")
        if (!AgentProtocol.requestId.matches(id)) return
        val action = request.optString("action")
        val payload = if (request.has("payload")) request.optJSONObject("payload") else JSONObject()
        val sent = request.optString("token")
        val processed = processed()
        requestSize[id] = size
        try {
            dispatch(scan, id, action, payload, sent, uri, size, processed, execute)
        } finally {
            requestSize.remove(id)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun dispatch(
        scan: Scan,
        id: String,
        action: String,
        payload: JSONObject?,
        sent: String,
        uri: Uri,
        size: Long,
        processed: Set<String>,
        execute: suspend (String, JSONObject) -> ActionResult,
    ) {
        val root = scan.root
        val authorized = authorization(action, scan)
        val result =
            when {
                !scan.accepts(sent, playlistSessionId()) -> {
                    ActionResult(AgentProtocol.STATUS_UNAUTHORIZED, error = AgentProtocol.ERROR_INVALID_TOKEN)
                }

                isActiveRequest(id) -> {
                    return
                }

                id in processed -> {
                    ActionResult(AgentProtocol.STATUS_DUPLICATE)
                }

                !AgentProtocol.isKnown(action) -> {
                    val status = if (AgentProtocol.requiresUi(action)) AgentProtocol.STATUS_REQUIRES_UI else AgentProtocol.STATUS_UNKNOWN_ACTION
                    ActionResult(status)
                }

                AgentProtocol.requiresUi(action) -> {
                    ActionResult(AgentProtocol.STATUS_REQUIRES_UI)
                }

                payload == null -> {
                    ActionResult(AgentProtocol.STATUS_INVALID, error = AgentProtocol.ERROR_INVALID_PAYLOAD)
                }

                AgentProtocol.forbiddenPayloadField(payload) != null -> {
                    ActionResult(AgentProtocol.STATUS_INVALID, error = AgentProtocol.ERROR_UNSUPPORTED_FIELD)
                }

                !hasPermissions(action, payload) -> {
                    ActionResult(AgentProtocol.STATUS_BLOCKED)
                }

                !authorized() -> {
                    ActionResult(AgentProtocol.STATUS_BLOCKED)
                }

                action == "agent.cancel" -> {
                    cancelAuthorized(payload, authorized)
                }

                action in AgentProtocol.confirmationActions -> {
                    val confirmation = requestConfirmation(id, action, payload, uri, size, root, authorized)
                    if (confirmation.status == AgentProtocol.STATUS_SUCCESS) return
                    confirmation
                }

                else -> {
                    val worker =
                        workScope.launch {
                            try {
                                finalize(root, id, action, uri, executeSafely(action, payload, id, authorized, execute))
                            } catch (_: Exception) {
                                Unit
                            }
                        }
                    synchronized(workers) { workers[id] = worker }
                    worker.invokeOnCompletion { synchronized(workers) { workers.remove(id) } }
                    return
                }
            }
        withContext(Dispatchers.IO) { finalize(root, id, action, uri, result) }
    }

    private suspend fun readRequest(uri: Uri) =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        check(out.size() + n <= 32768)
                        out.write(buffer, 0, n)
                    }
                    JSONObject(out.toString("UTF-8"))
                }
            }.getOrNull()
        }

    internal suspend fun hasPermissions(
        action: String,
        payload: JSONObject,
    ): Boolean = withContext(Dispatchers.IO) { permissionsGranted(action, payload) }

    internal fun permissionsGranted(
        action: String,
        payload: JSONObject,
    ): Boolean {
        val keys = AgentProtocol.permissionsFor(action).orEmpty().toMutableSet()
        val target = payload.optString("target")
        when {
            action == "like.read" || action == "like.set" -> {
                keys += if (target == "cloud") "agentOnline" else "agentLibrary"
            }

            action == "lyrics.import" || action == "lyrics.clear" -> {
                keys += "agentLibrary"
            }

            AgentProtocol.isPlaylist(action) -> {
                keys +=
                    when (payload.opt("source")) {
                        "local" -> "agentLibrary"
                        NETEASE_HARNESS_SOURCE -> "agentOnline"
                        else -> return false
                    }
                if (payload.opt("operation") == "play") keys += "agentPlayback"
                if (payload.opt("operation") == "reorder") keys += "agentReorder"
                if (action == "playlist.delete" || payload.opt("operation") in playlistEdits) keys += "agentPlaylists"
            }
        }
        return keys.all { repository.prefs.getBoolean(it, AgentProtocol.permissionDefaults.getValue(it)) }
    }

    private fun authorization(
        action: String,
        scan: Scan,
    ): () -> Boolean {
        if (action != "agent.cancel" && !AgentProtocol.isPlaylist(action) && !AgentProtocol.commitsPlayback(action) && action !in AgentProtocol.confirmationActions) return { true }
        val session = scan.playlistSession
        return {
            playlistSessionId() == session && repository.prefs.getBoolean("bridgeEnabled", false) &&
                repository.prefs.getString("bridgeFolder", null) == scan.root.toString() &&
                context.checkUriPermission(
                    scan.root,
                    Process.myPid(),
                    Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                ) == PackageManager.PERMISSION_GRANTED
        }
    }

    internal suspend fun commitPlayback(
        action: String,
        payload: JSONObject,
        submit: () -> ActionResult,
    ): ActionResult =
        withContext(Dispatchers.Main.immediate) {
            val caller = currentCoroutineContext()
            val request = caller[RequestDescriptor] ?: return@withContext submit()
            // Settings changes also run on Main. Settle with native acceptance before agent.cancel can win.
            request.commit(caller) {
                if (request.action != action || !request.authorized() || !permissionsGranted(action, payload)) {
                    ActionResult(AgentProtocol.STATUS_BLOCKED)
                } else {
                    caller.ensureActive()
                    submit()
                }
            }
        }

    internal suspend fun executeSafely(
        action: String,
        payload: JSONObject,
        requestId: String,
        authorized: () -> Boolean = { true },
        execute: suspend (String, JSONObject) -> ActionResult,
    ): ActionResult {
        if (!isActiveRequest(requestId)) reserve(requestId)
        val bytes = requestSize[requestId] ?: payload.toString().length.toLong()
        val descriptor = RequestDescriptor(requestId, action, System.currentTimeMillis(), bytes, authorized)
        synchronized(inFlight) { inFlight[requestId] = descriptor }
        try {
            return coroutineScope {
                val execution =
                    async {
                        descriptor.register(currentCoroutineContext()[Job]!!)
                        val result =
                            try {
                                if (!descriptor.authorized()) {
                                    ActionResult(AgentProtocol.STATUS_BLOCKED)
                                } else if (AgentProtocol.commitsPlayback(action) || action == "online.search" || AgentProtocol.isPlaylist(action)) {
                                    withContext(descriptor) { execute(action, payload) }
                                } else {
                                    execute(action, payload)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                ActionResult(AgentProtocol.STATUS_FAILED)
                            }
                        descriptor.settle(result)
                    }
                val result =
                    withTimeout(45_000L) {
                        select<ActionResult> {
                            execution.onAwait { it }
                            descriptor.cancellation.onAwait { descriptor.settledResult()!! }
                        }
                    }
                descriptor.settle(result)
            }
        } catch (timeout: TimeoutCancellationException) {
            return descriptor.settle(ActionResult(AgentProtocol.STATUS_TIMEOUT))
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            // The cancelled child can win select even though the request already has a final receipt.
            return descriptor.settledResult()?.takeIf { it.status == AgentProtocol.STATUS_CANCELLED || AgentProtocol.commitsPlayback(action) } ?: throw cancelled
        } catch (_: Exception) {
            return descriptor.settle(ActionResult(AgentProtocol.STATUS_FAILED))
        } finally {
            synchronized(inFlight) { inFlight.remove(requestId) }
            requestSize.remove(requestId)
        }
    }

    private suspend fun cancelAuthorized(
        payload: JSONObject,
        authorized: () -> Boolean,
    ): ActionResult =
        withContext(Dispatchers.Main.immediate) {
            if (!authorized() || !permissionsGranted("agent.cancel", payload)) return@withContext ActionResult(AgentProtocol.STATUS_BLOCKED)
            cancelRequest(payload.opt("target_request_id") as? String ?: "")
        }

    internal fun cancelRequest(target: String): ActionResult {
        if (!AgentProtocol.requestId.matches(target)) return ActionResult(AgentProtocol.STATUS_INVALID, error = AgentProtocol.ERROR_INVALID_REQUEST_ID)
        val waiting = claimPending(target) { it.action == "playlist.delete" }
        if (waiting != null) {
            workScope.launch {
                try {
                    finalize(waiting.root, target, waiting.action, waiting.uri, ActionResult(AgentProtocol.STATUS_CANCELLED))
                } finally {
                    finishPending(target, waiting)
                }
            }
            return ActionResult()
        }
        val descriptor =
            synchronized(inFlight) {
                inFlight[target]
            } ?: return ActionResult(AgentProtocol.STATUS_CONFLICT)
        return if (descriptor.cancel()) ActionResult() else ActionResult(AgentProtocol.STATUS_CONFLICT)
    }

    private fun claimPending(
        id: String,
        matches: (PendingRequest) -> Boolean = { true },
    ): PendingRequest? =
        synchronized(pending) {
            pending[id]?.takeIf { matches(it) && resolvingPending.add(id) }?.also { publishPendingConfirmations() }
        }

    private fun finishPending(
        id: String,
        request: PendingRequest,
    ) {
        deleteQuietly(request.destination)
        synchronized(pending) {
            pending.remove(id)
            resolvingPending.remove(id)
            publishPendingConfirmations()
        }
        requestSize.remove(id)
    }

    // Hold the pending monitor so publishers cannot overwrite newer snapshots.
    private fun publishPendingConfirmations() {
        pendingConfirmationState.value =
            pending.mapNotNull { (id, request) ->
                if (id in resolvingPending) null else PendingConfirmation(id, request.action, request.label)
            }
    }

    private suspend fun requestConfirmation(
        id: String,
        action: String,
        payload: JSONObject,
        uri: Uri,
        size: Long,
        root: Uri,
        authorized: () -> Boolean,
    ): ActionResult =
        withContext(Dispatchers.IO) {
            val target =
                if (action == "playlist.delete") {
                    playlistDeletionTarget(payload)
                        ?: return@withContext ActionResult(AgentProtocol.STATUS_INVALID, error = "stale_reference")
                } else {
                    null
                }
            val destination =
                createDocument(root, "$id.pending.json")
                    ?: return@withContext ActionResult(AgentProtocol.STATUS_FAILED)
            val createdAt = clock()
            val written =
                runCatching {
                    context.contentResolver.openOutputStream(destination, "wt")?.use { output ->
                        output.write(
                            JSONObject()
                                .put("request_id", id)
                                .put("action", action)
                                .put("status", AgentProtocol.STATUS_REQUIRES_CONFIRMATION)
                                .put("created_at", Instant.ofEpochMilli(createdAt).toString())
                                .put("bytes", size)
                                .toString(2)
                                .toByteArray(),
                        )
                    } != null
                }.getOrDefault(false)
            if (!written) {
                deleteQuietly(destination)
                return@withContext ActionResult(AgentProtocol.STATUS_FAILED)
            }
            if (!isActiveRequest(id)) reserve(id)
            val stillAuthorized = { authorized() && (target == null || playlistDeletionTarget(payload) == target) }
            requestSize[id] = size
            synchronized(pending) {
                pending[id] = PendingRequest(action, payload, uri, destination, root, createdAt, size, target?.label, stillAuthorized)
                publishPendingConfirmations()
            }
            ActionResult()
        }

    private suspend fun clearExpiredPending(
        root: Uri,
        files: List<Triple<String, Uri, Long>>,
    ) {
        val now = clock()
        val names = files.map { it.first }.toSet()
        val stale =
            withContext(Dispatchers.IO) {
                runCatching {
                    files(root)
                        .filter { it.first.endsWith(".pending.json") }
                        .mapNotNull { (name, uri, _) ->
                            val documentId = readPending(uri) ?: return@mapNotNull null
                            val id = documentId.optString("request_id")
                            val created = runCatching { Instant.parse(documentId.optString("created_at")).toEpochMilli() }.getOrNull() ?: return@mapNotNull null
                            Triple(id, uri, created)
                        }.filter { (id, _, created) ->
                            (now - created > PENDING_LIFETIME_MILLIS || id + ".request.json" !in names) && !isActiveRequest(id)
                        }
                }.getOrDefault(emptyList())
            }
        stale.forEach { (id, uri, _) ->
            synchronized(pending) {
                if (pending.remove(id) != null) publishPendingConfirmations()
            }
            requestSize.remove(id)
            withContext(Dispatchers.IO) { deleteQuietly(uri) }
            finalize(root, id, "", uri, ActionResult(AgentProtocol.STATUS_TIMEOUT))
        }
        val memory =
            synchronized(pending) {
                pending.entries
                    .filter { (id, request) -> id !in resolvingPending && now - request.createdAt > PENDING_LIFETIME_MILLIS }
                    .onEach { (id, _) -> resolvingPending.add(id) }
                    .map { (id, request) -> id to request }
                    .also { if (it.isNotEmpty()) publishPendingConfirmations() }
            }
        withContext(Dispatchers.IO + NonCancellable) {
            memory.forEach { (id, request) ->
                try {
                    finalize(request.root, id, request.action, request.uri, ActionResult(AgentProtocol.STATUS_TIMEOUT))
                } finally {
                    finishPending(id, request)
                }
            }
        }
    }

    private fun readPending(uri: Uri) =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input -> JSONObject(input.bufferedReader(Charsets.UTF_8).readText()) }
        }.getOrNull()

    private fun isActiveRequest(id: String) =
        synchronized(pending) { id in pending } ||
            synchronized(inFlight) { id in inFlight } ||
            synchronized(workers) { id in workers }

    private suspend fun reserve(requestId: String) =
        withContext(Dispatchers.IO) {
            val previous = processed()
            check(
                repository.prefs
                    .edit()
                    .putStringSet("bridgeProcessed", (previous.toList().takeLast(499) + requestId).toSet())
                    .commit(),
            )
        }

    private suspend fun processed() = withContext(Dispatchers.IO) { repository.prefs.getStringSet("bridgeProcessed", emptySet()).orEmpty() }

    private suspend fun finalize(
        root: Uri,
        id: String,
        action: String,
        uri: Uri,
        result: ActionResult,
    ): ActionResult =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("request_id", id)
                    .put("action", action)
                    .put("status", result.status)
                    .put("ok", result.status == AgentProtocol.STATUS_SUCCESS)
                    .put("created_at", Instant.now().toString())
            result.error?.let { body.put("error", it) }
            result.data?.let { body.put("data", it) }
            val target = createDocument(root, "$id.result.json")
            if (target != null) {
                runCatching {
                    context.contentResolver.openOutputStream(target, "wt")?.use { it.write(body.toString(2).toByteArray()) }
                }
                if (result.status != AgentProtocol.STATUS_UNAUTHORIZED && id !in repository.prefs.getStringSet("bridgeProcessed", emptySet()).orEmpty()) reserve(id)
                deleteQuietly(uri)
            }
            // Never persist the request payload or token.
            repository.db.log(action.take(80), "agent", result.status)
            result
        }

    private fun createDocument(
        root: Uri,
        displayName: String,
    ): Uri? =
        runCatching {
            DocumentsContract.createDocument(
                context.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(root, DocumentsContract.getTreeDocumentId(root)),
                "application/json",
                displayName,
            )
        }.getOrNull()

    private fun deleteQuietly(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    private fun files(root: Uri): List<Triple<String, Uri, Long>> {
        val child = DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getTreeDocumentId(root))
        return context.contentResolver
            .query(
                child,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(Triple(cursor.getString(0), DocumentsContract.buildDocumentUriUsingTree(root, cursor.getString(1)), cursor.getLong(2)))
                    }
                }
            }.orEmpty()
    }
}
