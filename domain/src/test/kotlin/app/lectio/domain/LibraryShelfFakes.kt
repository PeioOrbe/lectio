package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.text
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Lo que comparten los tests de los estantes, el corpus y el trozo que se puede medir (fase 11, capa E):
 * entradas de la biblioteca y fichas hechas a mano, y los fragmentos que dicen hasta dónde se leyó un trozo.
 */
@Suppress("LongParameterList") // cada parámetro, con nombre y un valor neutro: el test pone solo los suyos
object ShelfBooks {
    /** Una entrada de la biblioteca con lo que miran los estantes, los autores y las series. */
    fun entry(
        id: String,
        chunkCount: Int = 4,
        chunksRead: Int = 0,
        lastReadAtMillis: Long? = null,
        readWholeBeforeChunks: Boolean = false,
        record: TextRecord = text(id),
    ): LibraryEntry = LibraryEntry(
        text = record,
        chunkCount = chunkCount,
        chunksRead = chunksRead,
        lastReadAt = lastReadAtMillis?.let { Instant.ofEpochMilli(it) },
        readWholeBeforeChunks = readWholeBeforeChunks,
    )

    /**
     * Una ficha hecha a mano. [chapters], los capítulos en orden, cada uno con su etiqueta («» sin título) y
     * cuántos trozos empiezan en él; sin capítulos, [plainChunks] trozos en uno solo sin segmento. [read],
     * las posiciones leídas; [marker], la de «Seguir leyendo» (null: no hay por dónde seguir).
     */
    fun overview(
        chapters: List<Pair<String, Int>> = emptyList(),
        plainChunks: Int = 0,
        read: Set<Int> = emptySet(),
        marker: Int? = null,
        id: String = "b",
    ): TextOverview {
        var position = 0
        val entries = if (chapters.isEmpty()) {
            listOf(ChapterEntry(chapter = null, chunks = List(plainChunks) { chunk(id, position++, 0, read) }))
        } else {
            chapters.mapIndexed { c, (label, count) ->
                val start = c * CHAPTER_CHARS
                val chapter = segment("${id}c$c", id, SegmentKind.CHAPTER, c, start, start + CHAPTER_CHARS, label)
                ChapterEntry(chapter, List(count) { chunk(id, position++, start, read) })
            }
        }
        val all = entries.flatMap { it.chunks }
        return TextOverview(
            text = text(id),
            chapters = entries,
            chunkCount = all.size,
            chunksRead = all.count { it.read },
            suggestion = ReadingSuggestion(continueWith = marker?.let { all[it] }, repeat = null),
            lastSession = null,
            noteCount = 0,
        )
    }

    /** El marcador de [overview] en su palabra 0, sin lugar: lo que mira `chapterNumber`. */
    fun progress(overview: TextOverview): BookProgress =
        BookProgress(overview, overview.suggestion.continueWith?.let { ReadingPosition(it, word = 0) }, place = null)

    /** El id del trozo [position] de las fichas de [overview]. */
    fun chunkId(
        position: Int,
        id: String = "b",
    ): String = "${id}k$position"

    /** Un fragmento de la sesión [sessionId] que se cerró en [endedAtMillis] con su última palabra en [endWord]. */
    fun fragment(
        id: String,
        sessionId: String,
        endedAtMillis: Long,
        endWord: Int,
    ) = BlockRecord(
        id = id, sessionId = sessionId, orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = Instant.ofEpochMilli(endedAtMillis - 500), endedAt = Instant.ofEpochMilli(endedAtMillis),
        nominalWpm = 300, achievedWpm = 290.0, wordsPresented = 10, charsPresented = 50, syllablesPresented = 20,
        itemsPresented = 10, activeMillis = 500, nominalMillis = 500, backtrackCount = 0, timingErrorMeanNanos = 0,
        timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0, timingEventCount = 9,
        comprehension = null, comprehensionCorrected = null, accuracy = null,
        startWordIndex = if (endWord < 0) endWord else 0, endWordIndex = endWord,
        stepIndex = SessionStepRecord.MIRROR_STEP,
    )

    private const val CHAPTER_CHARS = 1_000
    private const val CHUNK_CHARS = 10

    private fun chunk(
        id: String,
        position: Int,
        chapterStart: Int,
        read: Set<Int>,
    ): ChunkEntry {
        val start = chapterStart + position * CHUNK_CHARS
        val record = segment(chunkId(position, id), id, SegmentKind.CHUNK, position, start, start + CHUNK_CHARS)
        return ChunkEntry(record, position, read = position in read)
    }
}

/**
 * Las sesiones de [inner] contando de qué textos se piden las lecturas (`observeReadingsOf`): que el corpus
 * no las pida para un curado sin empezar.
 */
class CountingReadings(private val inner: FakeSessionRepository) : SessionRepository by inner {
    val asked = mutableListOf<String>()

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> {
        asked += textId
        return inner.observeReadingsOf(textId)
    }
}
