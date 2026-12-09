package com.longzhousz.ami.data

import com.longzhousz.ami.core.SongLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Line indices refer to the same parsed, sorted document used by the lyrics screen. */
internal data class StoredLyricHit(
    val songId: String,
    val revision: String,
    val lineIndex: Int,
    val text: String,
    val timeMs: Long?,
    private val excerptStart: Int = 0,
) {
    fun matches(document: SongLyrics): Boolean {
        val line = document.lines.getOrNull(lineIndex)
        return revision == document.revision && line != null && line.time == timeMs && line.text.startsWith(text, excerptStart)
    }
}

internal data class StoredLyricCursor(
    val songId: String,
    val lineIndex: Int,
)

internal data class StoredLyricPage(
    val hits: List<StoredLyricHit>,
    val next: StoredLyricCursor?,
)

private const val SONG_BATCH_SIZE = 48
private const val HIT_PAGE_SIZE = 24

internal suspend fun searchStoredLyrics(
    db: LibraryDatabase,
    query: String,
    onlyFavorites: Boolean,
    cursor: StoredLyricCursor?,
): StoredLyricPage =
    withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext StoredLyricPage(emptyList(), null)
        val hits = mutableListOf<StoredLyricHit>()
        // A caseless literal (e.g. a Chinese character) can reject most originals inside SQLite.
        // Structured lyrics may have escaped/split text; always let the production parser check those.
        val literal = needle.firstOrNull { it.isLetterOrDigit() && it.lowercaseChar() == it.uppercaseChar() }
        var from = cursor?.songId.orEmpty()
        var inclusive = true
        do {
            ensureActive()
            val batch = db.lyricCandidates(from, inclusive, onlyFavorites, literal)
            for (candidate in batch) {
                if (!candidate.possible) continue
                ensureActive()
                val document = db.songLyrics(candidate.id, includeTranslation = false)
                val start = if (candidate.id == cursor?.songId) cursor.lineIndex else 0
                if (!document.original.contains(needle.first(), ignoreCase = true) && '{' !in document.original) continue
                for (index in start until document.lines.size) {
                    val line = document.lines[index]
                    val match = line.text.indexOf(needle, ignoreCase = true)
                    if (match < 0) continue
                    if (hits.size == HIT_PAGE_SIZE) {
                        return@withContext StoredLyricPage(hits, StoredLyricCursor(candidate.id, index))
                    }
                    // An imported document can contain a single multi-megabyte line. Keep only its matching passage.
                    val excerptStart = (match - 48).coerceIn(0, (line.text.length - 192).coerceAtLeast(0))
                    val excerpt = line.text.substring(excerptStart, (excerptStart + 192).coerceAtMost(line.text.length))
                    hits.add(StoredLyricHit(candidate.id, document.revision, index, excerpt, line.time, excerptStart))
                }
            }
            if (batch.size < SONG_BATCH_SIZE) break
            from = batch.last().id
            inclusive = false
        } while (true)
        StoredLyricPage(hits, null)
    }

private data class LyricCandidate(
    val id: String,
    val possible: Boolean,
)

/** The cursor only carries IDs and match flags, even for originals larger than CursorWindow. */
private fun LibraryDatabase.lyricCandidates(
    from: String,
    inclusive: Boolean,
    onlyFavorites: Boolean,
    literal: Char?,
): List<LyricCandidate> {
    val bound = if (inclusive) ">=" else ">"
    val favorites = if (onlyFavorites) "AND favorite=1" else ""
    val raw = "CASE WHEN o.has_original=1 THEN o.original WHEN s.has_lyrics=1 THEN l.original ELSE n.original END"
    val possible =
        if (literal == null) {
            "o.has_original=1 OR s.has_lyrics=1 OR n.has_original=1"
        } else {
            "instr($raw,?2)>0 OR instr($raw,'{')>0"
        }
    val args = if (literal == null) arrayOf(from) else arrayOf(from, literal.toString())
    return readableDatabase
        .rawQuery(
            """WITH windowed AS (
            SELECT id,netease_id,has_lyrics FROM songs WHERE id$bound?1 $favorites ORDER BY id LIMIT $SONG_BATCH_SIZE
        )
        SELECT s.id,CASE WHEN $possible THEN 1 ELSE 0 END FROM windowed s
        LEFT JOIN lyric_overrides o ON o.song_id=s.id
        LEFT JOIN netease_lyrics n ON n.music_id=s.netease_id
        ${if (literal != null) "LEFT JOIN song_lyrics l ON l.song_id=s.id" else ""}
        ORDER BY s.id""",
            args,
        ).use { rows ->
            buildList { while (rows.moveToNext()) add(LyricCandidate(rows.getString(0), rows.getInt(1) != 0)) }
        }
}
