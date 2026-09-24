package app.lectio.feature.drills

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ChunkEntry
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ReadingSuggestion
import app.lectio.domain.TextOverview
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * El trozo de las columnas con texto continuo (docs/10 §119c): el de «Seguir leyendo», con la misma regla
 * que el inicio —el texto leído más recientemente que no está terminado— y el trozo que su ficha propone.
 */
class ColumnsTextMappingTest : StringSpec({
    "sigue el texto leído más recientemente que no está terminado y tiene trozos" {
        val older = entry("viejo", lastReadAt = Instant.parse("2026-09-20T10:00:00Z"))
        val newer = entry("nuevo", lastReadAt = Instant.parse("2026-09-23T10:00:00Z"))
        val finished = entry("leido", lastReadAt = Instant.parse("2026-09-24T10:00:00Z"), chunksRead = 4)
        val unread = entry("sin-leer", lastReadAt = null)
        val whole = entry("sin-trozos", lastReadAt = Instant.parse("2026-09-24T11:00:00Z"), chunkCount = 0)

        DrillsMapping.continueCandidate(listOf(older, newer, finished, unread, whole))?.text?.id shouldBe "nuevo"
        DrillsMapping.continueCandidate(listOf(finished, unread)).shouldBeNull()
    }

    "el trozo es el que la ficha propone, con su número entre los del texto" {
        DrillsMapping.columnsText(overview(continueWith = 2)) shouldBe ColumnsText(
            textId = "t1",
            segmentId = "t1-k2",
            title = "Sobre la memoria",
            chunkNumber = 3,
            chunkCount = 4,
        )
    }

    "sin texto, o con el texto terminado, no hay trozo y la entrada lo dice" {
        DrillsMapping.columnsText(null).shouldBeNull()
        DrillsMapping.columnsText(overview(continueWith = null)).shouldBeNull()
    }

    "la lista lleva el trozo de las columnas" {
        val columns = ColumnsText("t1", "t1-k0", "Sobre la memoria", 1, 4)
        DrillsMapping.state(emptyMap(), columns).columnsText shouldBe columns
        DrillsMapping.state(emptyMap()).columnsText.shouldBeNull()
    }
})

private fun text(
    id: String,
    title: String = "Sobre la memoria",
) = TextRecord(
    id = id, title = title, author = null, source = TextSource.PDF, originalUri = null,
    contentPath = "texts/$id.txt", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
    genreAssignedBy = AssignedBy.USER, wordCount = 2_000, charCount = 10_000, syllableCount = 4_000,
    sentenceCount = 120, paragraphCount = 30, inflesz = 60.0, fernandezHuerta = null, meanWordLength = 5.0,
    meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.4, ocrUsed = false,
    extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null, isCurated = false,
)

private fun entry(
    id: String,
    lastReadAt: Instant?,
    chunkCount: Int = 4,
    chunksRead: Int = 1,
) = LibraryEntry(text = text(id), chunkCount = chunkCount, chunksRead = chunksRead, lastReadAt = lastReadAt)

/** «Sobre la memoria» en cuatro trozos, el primero leído, con la ficha proponiendo [continueWith]. */
private fun overview(continueWith: Int?): TextOverview {
    val chunks = (0 until 4).map { i ->
        ChunkEntry(
            segment = TextSegmentRecord(
                id = "t1-k$i", textId = "t1", kind = SegmentKind.CHUNK, label = "", orderIndex = i,
                charStart = i * 100, charEnd = (i + 1) * 100, contentHash = "h$i", wordCount = 500,
                syllableCount = 1_000, difficultyScore = 0.4, genreOverride = null, hasQuestionSet = false,
            ),
            position = i,
            read = i == 0,
        )
    }
    return TextOverview(
        text = text("t1"),
        chapters = listOf(ChapterEntry(chapter = null, chunks = chunks)),
        chunkCount = chunks.size,
        chunksRead = 1,
        suggestion = ReadingSuggestion(continueWith = continueWith?.let { chunks[it] }, repeat = chunks[0]),
        lastSession = null,
        noteCount = 0,
    )
}
