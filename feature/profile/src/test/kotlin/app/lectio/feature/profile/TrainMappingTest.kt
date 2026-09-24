package app.lectio.feature.profile

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.domain.ChunkPosition
import app.lectio.domain.ProgramPlan
import app.lectio.domain.StartSuggestion
import app.lectio.domain.TextRequirement
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** Lo que «Entrenar» enseña del plan (docs/02 §4, docs/07 §6) y de dónde sale su WPM de partida. */
class TrainMappingTest : StringSpec({

    fun ready(
        segmentId: String = "k1",
        position: ChunkPosition? = ChunkPosition(index = 1, total = 5, label = "Capítulo 3"),
        words: Int = 520,
        level: Int = 3,
    ) = ProgramPlan.Ready(
        level = Samples.table[level],
        textId = "t",
        title = "Sobre la memoria",
        genre = TextGenre.DIVULGACION,
        segmentId = segmentId,
        chunkPosition = position,
        wordCount = words,
        mode = ReadingMode.GUIDED_FIXATIONS,
        presentation = Samples.table[level].presentation,
    )

    "un trozo: el nivel, el texto, «Capítulo 3 · trozo 2 de 5» y el WPM con su procedencia" {
        val state = TrainMapping.ready(ready(), StartSuggestion(300, SessionRole.STANDARD, fromAdaptive = true), 3)
        state.level.id shouldBe 3
        state.textId shouldBe "t"
        state.segmentId shouldBe "k1"
        state.chunk shouldBe ChunkLabel(chapter = "Capítulo 3", number = 2, of = 5)
        state.wordCount shouldBe 520
        state.fixationsPerLine shouldBe 3
        state.startWpm shouldBe 300
        state.startFromAdaptive.shouldBeTrue()
        state.probe.shouldBeFalse()
        state.groupsPending.shouldBeFalse()
    }

    "el texto completo abre su único trozo y no lleva posición, y el WPM de los ajustes lo dice" {
        val state = TrainMapping.ready(
            ready(segmentId = "unico", position = null, words = 720, level = 6),
            StartSuggestion(250, SessionRole.STANDARD, fromAdaptive = false),
            2,
        )
        state.segmentId shouldBe "unico"
        state.chunk.shouldBeNull()
        state.wordCount shouldBe 720
        state.startFromAdaptive.shouldBeFalse()
    }

    "un sondeo se dice" {
        TrainMapping.ready(
            ready(),
            StartSuggestion(345, SessionRole.PROBE, fromAdaptive = true),
            3,
        ).probe.shouldBeTrue()
    }

    "una posición sin trozos no da etiqueta: «trozo 0 de 5» no dice nada" {
        TrainMapping.chunkLabel(ChunkPosition(index = -1, total = 5, label = "")).shouldBeNull()
        TrainMapping.chunkLabel(ChunkPosition(index = 0, total = 0, label = "")).shouldBeNull()
        TrainMapping.chunkLabel(null).shouldBeNull()
    }

    "sin texto, el nivel y su requisito pasan tal cual" {
        val requirement = TextRequirement(chunk = false, minWords = 600, maxWords = 900, difficultyAbove = null)
        val state = TrainMapping.noText(ProgramPlan.NoText(Samples.table[6], requirement))
        state.level.id shouldBe 6
        state.requirement shouldBe requirement
        state.groupsPending.shouldBeFalse()
    }

    "en los niveles de grupos (2 y 4) se dice que esta sesión no aplica su palanca, con plan y sin él" {
        val suggestion = StartSuggestion(250, SessionRole.STANDARD, fromAdaptive = false)
        val requirement = TextRequirement(chunk = true, minWords = 400, maxWords = 600, difficultyAbove = null)
        (1..9).forEach { id ->
            withClue("nivel $id") {
                val groups = id == 2 || id == 4
                TrainMapping.ready(ready(level = id), suggestion, 3).groupsPending shouldBe groups
                TrainMapping.noText(ProgramPlan.NoText(Samples.table[id], requirement)).groupsPending shouldBe groups
            }
        }
    }
})
