package com.longzhousz.ami.data

import android.content.Context
import android.util.AtomicFile
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer

/** This private, account-scoped data stays separate from portable UI layouts. */
internal class SceneStore(
    context: Context,
) : ScenePersistence {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "listening-scenes.json"))

    override suspend fun load(): List<SavedScene> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = file.openRead().use { it.readNBytes(MAX_BYTES + 1) }
                require(bytes.size <= MAX_BYTES)
                SceneCodec.decode(
                    Charsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(bytes))
                        .toString(),
                )
            } catch (error: FileNotFoundException) {
                if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw error
                emptyList()
            }
        }

    override suspend fun save(scenes: List<SavedScene>) =
        withContext(Dispatchers.IO) {
            val bytes = SceneCodec.encode(scenes).toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_BYTES) throw IOException("scene_store_full")
            val output = file.startWrite()
            var finished = false
            try {
                output.write(bytes)
                output.fd.sync()
                file.finishWrite(output)
                finished = true
            } finally {
                if (!finished) file.failWrite(output)
            }
            if (!file.openRead().use { it.readNBytes(bytes.size + 1) }.contentEquals(bytes)) throw IOException("scene_store_write")
        }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}

internal object SceneCodec {
    private fun ref(value: SceneTrackRef): JSONObject = JSONObject().put("source", value.source.name).put("id", value.id).put("owner", value.owner)

    private fun readRef(value: JSONObject) = SceneTrackRef(SceneSource.valueOf(value.getString("source")), value.getString("id"), if (value.isNull("owner")) null else value.getString("owner"))

    private fun <T> JSONArray.read(item: (JSONObject) -> T): List<T> = List(length()) { item(getJSONObject(it)) }

    fun encode(scenes: List<SavedScene>): String = JSONObject().put("version", 1).put("scenes", JSONArray(scenes.map(::encodeScene))).toString()

    private fun encodeScene(scene: SavedScene): JSONObject =
        JSONObject()
            .put("id", scene.id)
            .put("name", scene.spec.name)
            .put("minutes", scene.spec.targetMinutes)
            .put("mode", scene.spec.mode.name)
            .put(
                "sources",
                JSONArray(
                    scene.spec.sources.map { source ->
                        JSONObject()
                            .put("source", source.source.name)
                            .put("kind", source.kind.name)
                            .put("id", source.id)
                            .put("title", source.title)
                            .put("owner", source.owner)
                    },
                ),
            ).put(
                "tracks",
                JSONArray(
                    scene.tracks.map { track ->
                        ref(track.ref)
                            .put("title", track.title)
                            .put("artist", track.artist)
                            .put("album", track.album)
                            .put("durationMs", track.durationMs)
                    },
                ),
            ).put("pinned", JSONArray(scene.pinned.map(::ref)))
            .put("excluded", JSONArray(scene.excluded.map(::ref)))

    fun decode(encoded: String): List<SavedScene> {
        val input = JSONTokener(encoded)
        val root = input.nextValue() as? JSONObject ?: throw IllegalArgumentException("scene_document")
        require(input.nextClean() == '\u0000' && '\u0000' !in encoded)
        require(root.opt("version") == 1)
        val scenes = root.getJSONArray("scenes").read(::decodeScene)
        require(scenes.distinctBy { it.id }.size == scenes.size)
        return scenes
    }

    private fun decodeScene(value: JSONObject): SavedScene {
        val sources =
            value.getJSONArray("sources").read {
                SceneSourceRef(
                    SceneSource.valueOf(it.getString("source")),
                    SceneSourceKind.valueOf(it.getString("kind")),
                    it.getString("id"),
                    it.getString("title"),
                    if (it.isNull("owner")) null else it.getString("owner"),
                )
            }
        val spec = SceneSpec(value.getString("name"), sources, value.getInt("minutes"), SceneMode.valueOf(value.getString("mode")))
        require(spec.problem() == null)
        val tracks =
            value.getJSONArray("tracks").read {
                SceneTrack(readRef(it), it.getString("title"), it.getString("artist"), it.getString("album"), it.getLong("durationMs"))
            }
        val pinned = value.getJSONArray("pinned").read(::readRef).toSet()
        val excluded = value.getJSONArray("excluded").read(::readRef).toSet()
        require(tracks.isNotEmpty() && tracks.size <= 1000 && tracks.all { it.durationMs > 0 })
        val ids = tracks.map { it.ref }.toSet()
        require(ids.size == tracks.size && ids.containsAll(pinned) && ids.intersect(excluded).isEmpty())
        return SavedScene(value.getString("id"), spec, tracks, pinned, excluded)
    }
}
