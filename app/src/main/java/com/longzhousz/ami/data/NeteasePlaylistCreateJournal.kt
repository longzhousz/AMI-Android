package com.longzhousz.ami.data

import android.util.AtomicFile
import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID

internal data class NeteaseCreateTicket(
    val accountKey: String,
    val nameDigest: String,
    val marker: String,
    val id: String? = null,
    val finalized: Boolean = false,
) {
    fun accepts(name: String) = nameDigest == playlistDigest(name)

    companion object {
        fun start(
            accountKey: String,
            name: String,
        ) = NeteaseCreateTicket(accountKey, playlistDigest(name), "AMI-${UUID.randomUUID()}")
    }
}

/** Persistent, bounded receipts so an unacknowledged create can never be issued twice. */
internal class NeteasePlaylistCreateJournal(
    private val read: () -> String?,
    private val write: (String) -> Unit,
) {
    constructor(file: AtomicFile) : this({ readPlaylistJournal(file) }, { writePlaylistJournal(file, it) })

    fun find(key: String): NeteaseCreateTicket? =
        load().optJSONObject(key)?.let {
            NeteaseCreateTicket(
                it.getString("account"),
                it.getString("name"),
                it.getString("marker"),
                it.optString("id").takeIf(NETEASE_ID::matches),
                it.optBoolean("finalized"),
            )
        }

    fun record(
        key: String,
        ticket: NeteaseCreateTicket,
    ): Boolean {
        val data = load()
        if (!data.has(key) && data.length() >= MAX_RECEIPTS) return false
        val row =
            JSONObject()
                .put("account", ticket.accountKey)
                .put("name", ticket.nameDigest)
                .put("marker", ticket.marker)
                .put("id", ticket.id)
                .put("finalized", ticket.finalized)
        val encoded = data.put(key, row).toString()
        write(encoded)
        check(read() == encoded)
        return true
    }

    private fun load() = read()?.let(::JSONObject) ?: JSONObject()

    private companion object {
        const val MAX_RECEIPTS = 1024
    }
}

internal fun playlistCreateKey(context: HarnessContext): String? =
    context.requestId?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) }?.let {
        val namespace = if (context.caller == HarnessCaller.Bridge) "bridge" else context.sessionId
        playlistDigest(JSONArray(listOf(context.caller.name, namespace, it)).toString())
    }

private fun playlistDigest(value: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

private fun readPlaylistJournal(file: AtomicFile): String? =
    try {
        file.readFully().toString(Charsets.UTF_8)
    } catch (failure: FileNotFoundException) {
        if (file.baseFile.exists()) throw failure
        null
    }

private fun writePlaylistJournal(
    file: AtomicFile,
    value: String,
) {
    val stream = file.startWrite()
    try {
        stream.write(value.toByteArray(Charsets.UTF_8))
        stream.fd.sync()
        file.finishWrite(stream)
    } finally {
        if (stream.channel.isOpen) file.failWrite(stream)
    }
}
