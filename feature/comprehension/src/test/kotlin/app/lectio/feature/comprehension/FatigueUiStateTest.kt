package app.lectio.feature.comprehension

import app.lectio.core.model.ReadingMode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Exhaustive
import io.kotest.property.checkAll
import io.kotest.property.exhaustive.enum
import java.time.Instant

/**
 * Lo que la pantalla de fatiga deduce de su estado (docs/07 §7.3, docs/10 §135d y §136b): qué
 * escalas se piden según el modo, cuándo se puede guardar y qué fila sale de lo respondido.
 */
class FatigueUiStateTest : StringSpec({

    val four = listOf(
        FatigueScale.VISUAL,
        FatigueScale.MENTAL,
        FatigueScale.PERCEIVED_DIFFICULTY,
        FatigueScale.CONCENTRATION,
    )

    "la subvocalización solo se pregunta donde se lee una palabra o un grupo cada vez" {
        // docs/03 §2.6: «solo en sesiones RSVP», y los grupos son la misma manera de leer (docs/10 §92b)
        scalesFor(ReadingMode.RSVP) shouldContainExactly four + FatigueScale.SUBVOCALIZATION
        scalesFor(ReadingMode.RSVP_ORP) shouldContainExactly four + FatigueScale.SUBVOCALIZATION
        scalesFor(ReadingMode.CHUNKED) shouldContainExactly four + FatigueScale.SUBVOCALIZATION
        scalesFor(ReadingMode.CONVENTIONAL) shouldContainExactly four
        scalesFor(ReadingMode.CONVENTIONAL_PACED) shouldContainExactly four
        scalesFor(ReadingMode.GUIDED_FIXATIONS) shouldContainExactly four
    }

    "las cuatro de docs/07 §7.3 se piden en todos los modos, en su orden" {
        checkAll(Exhaustive.enum<ReadingMode>()) { mode ->
            scalesFor(mode).take(four.size) shouldContainExactly four
        }
    }

    "no se guarda hasta que todas las escalas pedidas están tocadas, la subvocalización incluida" {
        val form = FatigueUiState.Form(scales = scalesFor(ReadingMode.RSVP))
        form.canSave.shouldBeFalse()
        val fourRated = form.copy(ratings = four.associateWith { 5 })
        withClue("la subvocalización se pidió: un null en la fila diría «no se preguntó», y se preguntó") {
            fourRated.canSave.shouldBeFalse()
        }
        val all = fourRated.copy(ratings = fourRated.ratings + (FatigueScale.SUBVOCALIZATION to 2))
        all.canSave.shouldBeTrue()
        withClue("mientras se guarda, no se guarda dos veces") { all.copy(saving = true).canSave.shouldBeFalse() }
    }

    "sobre una página basta con las cuatro, y la fila deja la subvocalización a null: no se preguntó" {
        val form = FatigueUiState.Form(
            scales = scalesFor(ReadingMode.CONVENTIONAL),
            ratings = mapOf(
                FatigueScale.VISUAL to 3,
                FatigueScale.MENTAL to 5,
                FatigueScale.PERCEIVED_DIFFICULTY to 6,
                FatigueScale.CONCENTRATION to 7,
            ),
            note = "  ",
        )
        form.canSave.shouldBeTrue()
        val report = form.toReport("s1", Instant.ofEpochSecond(1_000), secondsSinceSessionEnd = 42)

        report.sessionId shouldBe "s1"
        report.visualFatigue shouldBe 3
        report.mentalFatigue shouldBe 5
        report.perceivedDifficulty shouldBe 6
        report.concentration shouldBe 7
        report.subvocalization.shouldBeNull()
        withClue("una nota en blanco no es una nota") { report.note.shouldBeNull() }
        report.secondsSinceSessionEnd shouldBe 42
    }

    "la fila no se construye a medias" {
        val incomplete = FatigueUiState.Form(scales = four, ratings = mapOf(FatigueScale.VISUAL to 1))
        shouldThrow<IllegalArgumentException> { incomplete.toReport("s1", Instant.EPOCH, 0) }
    }

    "sin responder es ausencia, no un valor: rated devuelve null y no un cero" {
        // docs/10 §136b: un valor por defecto llena la mitad de los registros con un 5 que nadie pensó
        val form = FatigueUiState.Form(scales = four)
        four.forEach { form.rated(it).shouldBeNull() }
        form.copy(ratings = mapOf(FatigueScale.VISUAL to 0)).rated(FatigueScale.VISUAL) shouldBe 0
    }
})
