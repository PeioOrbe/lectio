package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * La serie de un texto (v12, fase 11, G592) en el volcado: un libro con su serie y su número vuelve con
 * ellos, y un texto escrito por una versión anterior —sin las dos claves— vuelve **sin serie conocida**,
 * que en esas filas es el hecho y no un hueco.
 */
class TextRecordTest : StringSpec({
    val dump = Json { encodeDefaults = true }

    "un libro de una serie vuelve con su serie y su número, también uno con decimales" {
        listOf(1.0, 2.5, 12.0).forEach { index ->
            val text = TEXT.copy(series = "Episodios nacionales", seriesIndex = index)
            val encoded = dump.encodeToString(TextRecord.serializer(), text)
            withClue(index) { dump.decodeFromString(TextRecord.serializer(), encoded) shouldBe text }
        }
    }

    "sin serie conocida es null en los dos campos, y así nace" {
        TEXT.series.shouldBeNull()
        TEXT.seriesIndex.shouldBeNull()
        val encoded = dump.encodeToString(TextRecord.serializer(), TEXT)
        dump.decodeFromString(TextRecord.serializer(), encoded) shouldBe TEXT
    }

    "un texto volcado antes de la v12, sin las dos claves, se lee sin serie conocida" {
        val full = dump.encodeToJsonElement(TextRecord.serializer(), TEXT.copy(series = "x", seriesIndex = 1.0))
        val old = JsonObject(full.jsonObject.filterKeys { it != "series" && it != "seriesIndex" })
        val text = dump.decodeFromJsonElement(TextRecord.serializer(), old)
        text.series.shouldBeNull()
        text.seriesIndex.shouldBeNull()
        text shouldBe TEXT
    }
})

private val TEXT = TextRecord(
    id = "t1",
    title = "Trafalgar",
    author = "Benito Pérez Galdós",
    source = TextSource.EPUB,
    originalUri = null,
    contentPath = "texts/t1.txt",
    contentHash = "ab".repeat(32),
    language = "es",
    genre = TextGenre.LITERATURA,
    genreAssignedBy = AssignedBy.USER,
    wordCount = 52_000,
    charCount = 240_000,
    syllableCount = 98_000,
    sentenceCount = 3_100,
    paragraphCount = 900,
    inflesz = 55.2,
    fernandezHuerta = 60.1,
    meanWordLength = 4.6,
    meanSentenceLength = 16.8,
    rareWordRatio = null,
    lexiconId = "NONE",
    difficultyScore = 0.42,
    ocrUsed = false,
    extractionQuality = 1.0,
    importedAt = Instant.parse("2026-10-16T08:00:00Z"),
    lastOpenedAt = null,
    isCurated = false,
)
