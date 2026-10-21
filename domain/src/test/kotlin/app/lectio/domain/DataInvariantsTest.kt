package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.domain.IngestFixtures.PROSE
import app.lectio.domain.TestRecords.text
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.ExtractionQuality
import app.lectio.engine.ingest.ExtractionQualityReport
import app.lectio.engine.ingest.QualityConfig
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

/**
 * Los invariantes del modelo de datos que nada impone por sí solo, de la auditoría del 20-09-2026:
 * que una sesión y su trozo sean del mismo texto, que las medidas de los trozos sumen las del texto y
 * que la calidad dudosa se decida con un solo umbral.
 */
class DataInvariantsTest : StringSpec({
    val profile = SpanishProfile()
    val tokenizer = Tokenizer(profile)
    val device = DeviceContext("test", 1, 60f, powerSaveActive = false)

    /** Un texto pegado, con sus trozos, en un repositorio nuevo. */
    suspend fun imported(
        texts: FakeTextRepository,
        id: String,
        content: String,
    ) = ImportPastedText(texts, FakeSettingsRepository(), profile, fixedClock(0), CountingIds(id))(
        "T",
        content,
        TextGenre.DIVULGACION,
    )

    // --- una sesión y su trozo son del mismo texto ---

    "una sesión sobre un trozo lleva el textId de ese trozo" {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        val outcome = imported(texts, "a", List(30) { PROSE }.joinToString("\n"))
        val lifecycle = SessionLifecycle(sessions, fixedClock(1_000), CountingIds("s"), installedVersionCode = 1)
        val prepare = PrepareReading(texts, FakeSettingsRepository(), profile, CountingSeeds())
        val chunks = texts.segments(outcome.text.id, SegmentKind.CHUNK)
        (chunks.size > 1).shouldBeTrue() // con varios trozos el invariante dice algo
        chunks.forAll { chunk ->
            val session = lifecycle.start(
                material = prepare(outcome.text.id, chunk.id),
                mode = ReadingMode.RSVP,
                device = device,
                initialWpm = 300,
            )
            session.segmentId shouldBe chunk.id
            session.textId shouldBe chunk.textId
        }
    }

    "el trozo de otro texto no llega a ser material de lectura: la guarda de los trozos depende de eso" {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        val first = imported(texts, "a", List(30) { PROSE }.joinToString("\n"))
        val second = imported(texts, "b", "Otro texto distinto para que el hash no coincida. " + PROSE)
        val prepare = PrepareReading(texts, FakeSettingsRepository(), profile, CountingSeeds())
        val alien = texts.segments(second.text.id, SegmentKind.CHUNK).first()

        // por el id, ya lo comprobaba PrepareReading
        shouldThrow<IllegalArgumentException> { prepare(first.text.id, alien.id) }
        // y construyendo el material a mano, que es por donde entran las pantallas
        val material = prepare(first.text.id)
        shouldThrow<IllegalArgumentException> {
            ReadingMaterial(
                text = material.text,
                content = material.content,
                tokens = material.tokens,
                snapshot = material.snapshot,
                preferences = material.preferences,
                segment = alien,
            )
        }
    }

    // --- las medidas de los trozos suman las del texto ---

    "las palabras y los caracteres de los trozos guardados suman los del texto" {
        val texts = FakeTextRepository()
        val outcome = imported(texts, "a", List(30) { PROSE }.joinToString("\n"))
        val chunks = texts.segments(outcome.text.id, SegmentKind.CHUNK)
        (chunks.size > 1).shouldBeTrue()
        chunks.sumOf { it.wordCount } shouldBe outcome.text.wordCount
        // charCount es la misma unidad en los dos: letras y cifras (docs/04 §7.3)
        chunks.sumOf { it.charCount } shouldBe outcome.text.charCount
    }

    // --- un solo umbral de calidad dudosa (docs/05 §7) ---

    /** La sesión que se abriría sobre un texto de esta calidad de extracción. */
    suspend fun startedOn(quality: Double): SessionRecord {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        texts.put(text("t").copy(extractionQuality = quality), "Uno dos tres.")
        val material = PrepareReading(texts, FakeSettingsRepository(), profile, CountingSeeds())("t")
        return SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            .start(material, ReadingMode.RSVP, device, initialWpm = 300)
    }

    fun measure(
        body: String,
        known: Boolean,
    ): ExtractionQualityReport = ExtractionQuality.measure(ComposedText(body), tokenizer.tokenize(body), { known })

    "la sesión marca la calidad dudosa con el mismo umbral con el que el informe la llama baja" {
        // el umbral está en un solo sitio: la data class de los parámetros de la fórmula
        SessionLifecycle.LOW_EXTRACTION_QUALITY shouldBe QualityConfig().lowThreshold

        val clean = measure(PROSE, known = true)
        val broken = measure(PROSE, known = false) // ninguna palabra en el léxico: extracción mala
        clean.isLow.shouldBeFalse()
        broken.isLow.shouldBeTrue()
        startedOn(clean.score).extractionQualityLow shouldBe clean.isLow
        startedOn(broken.score).extractionQualityLow shouldBe broken.isLow

        // y la misma comparación, estricta, justo en el límite
        startedOn(QualityConfig().lowThreshold).extractionQualityLow.shouldBeFalse()
        startedOn(QualityConfig().lowThreshold - EPSILON).extractionQualityLow.shouldBeTrue()
    }
})

private const val EPSILON = 1e-9
