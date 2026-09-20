package app.lectio.qgen.curated

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.QuestionSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * Las dos entradas del corpus curado y por qué son dos (docs/06 §1): `find` para entrenar y
 * `findUnused` para una medida comparable.
 */
class CuratedGeneratorTest : StringSpec({

    val segment = TextSegmentRecord(
        id = "seg-1",
        textId = "txt-1",
        kind = SegmentKind.CHUNK,
        label = "",
        orderIndex = 0,
        charStart = 0,
        charEnd = 400,
        contentHash = "hash-1",
        wordCount = 300,
        syllableCount = 600,
        difficultyScore = 50.0,
        genreOverride = null,
        hasQuestionSet = false,
    )

    fun set(
        variant: String,
        tier: QualityTier,
    ) = GeneratedQuestionSet(
        segmentHash = segment.contentHash,
        generatorId = CuratedGenerator.ID,
        generatorVersion = "1.2",
        qualityTier = tier,
        language = "es",
        variant = variant,
        questions = listOf(
            GeneratedQuestion(
                type = QuestionType.LITERAL,
                stem = "¿Qué le ocurre a la tubería del pozo con los años?",
                options = listOf("Sobresale más", "Se hunde", "Se inclina", "Se oxida"),
                correctIndex = 0,
            ),
        ),
    )

    class Corpus(
        private val all: List<GeneratedQuestionSet>,
        private val unused: List<GeneratedQuestionSet> = emptyList(),
    ) : CuratedCorpus {
        override suspend fun setsFor(segmentHash: String) = all

        override suspend fun unusedSetsFor(segmentHash: String) = unused
    }

    "entrenando vale el mejor que haya, aunque sea un borrador de calidad B" {
        val generator = CuratedGenerator(Corpus(all = listOf(set("A", QualityTier.B))))

        generator.find(segment)!!.qualityTier shouldBe QualityTier.B
    }

    "pero una medida comparable solo admite A sin usar" {
        val generator = CuratedGenerator(
            Corpus(all = listOf(set("A", QualityTier.B)), unused = listOf(set("B", QualityTier.B))),
        )

        withClue("una variante sin usar pero sin revisar tampoco vale: la regla pide las dos cosas") {
            generator.findUnused(segment).shouldBeNull()
        }
    }

    "con una variante A sin usar, esa es" {
        val libre = set("B", QualityTier.A)
        val generator = CuratedGenerator(Corpus(all = listOf(set("A", QualityTier.A)), unused = listOf(libre)))

        generator.findUnused(segment) shouldBe libre
    }

    "agotadas las variantes, null: no se baja de calidad para salir del paso" {
        val generator = CuratedGenerator(Corpus(all = listOf(set("A", QualityTier.A))))

        generator.findUnused(segment).shouldBeNull()
    }

    "un segmento que no está en el corpus falla, y la cadena pasa al siguiente generador" {
        val generator = CuratedGenerator(Corpus(all = emptyList()))

        val result = generator.generate("texto", segment, QuestionSpec(seed = 1L))

        result.isFailure shouldBe true
    }
})
