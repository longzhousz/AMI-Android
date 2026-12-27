package com.longzhousz.ami.data

import com.longzhousz.ami.core.scenes.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Version 1 of AMI's private listening buttons. Files and access decisions stay on the device. */
object SceneCodec {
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
