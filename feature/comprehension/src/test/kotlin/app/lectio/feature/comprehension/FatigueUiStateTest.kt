package app.lectio.feature.comprehension

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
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
 * escalas se piden según la clase de sesión y el modo, cuándo se puede guardar y qué fila sale de lo
 * respondido.
 */
class FatigueUiStateTest : StringSpec({

    val four = listOf(
        FatigueScale.VISUAL,
        FatigueScale.MENTAL,
        FatigueScale.PERCEIVED_DIFFICULTY,
        FatigueScale.CONCENTRATION,
    )

    "la subvocalización solo se pregunta donde se lee una palabra o un grupo cada vez" {
        // La línea ✅ de docs/10 §135d: en las familias palabra a palabra y grupos. docs/03 §2.6 dice
        // «solo en sesiones RSVP»; el modo 4 entra porque presenta un grupo cada vez en la misma línea
        // temporal que el RSVP (docs/09 G67). Las zonas del modo 5 van sobre una página, y no.
        scalesFor(ReadingMode.RSVP) shouldContainExactly four + FatigueScale.SUBVOCALIZATION
        scalesFor(ReadingMode.RSVP_ORP) shouldContainExactly four + FatigueScale.SUBVOCALIZATION
        scalesFor(ReadingMode.CHUNKED) shouldContainExactly four + FatigueScale.SUBVOCALIZATION
        scalesFor(ReadingMode.CONVENTIONAL) shouldContainExactly four
        scalesFor(ReadingMode.CONVENTIONAL_PACED) shouldContainExactly four
        scalesFor(ReadingMode.GUIDED_FIXATIONS) shouldContainExactly four
    }

    "en una lectura de un texto, las cuatro escalas se piden en todos los modos, en su orden" {
        // La corta y la completa se distinguen por su clase de sesión, no por el modo: una lectura de
        // un texto es la de la fase 5, y pregunta las cuatro.
        checkAll(Exhaustive.enum<ReadingMode>()) { mode ->
            scalesFor(mode).take(four.size) shouldContainExactly four
            scalesFor(SessionPlanKind.READING, mode) shouldContainExactly scalesFor(mode)
        }
    }

    "la corta pregunta solo la visual y la mental, sea cual sea el modo de la sesión" {
        // docs/07 §7.2 («Fatiga (2 escalas)») y docs/10 §135d: las dos que lee la modulación por fatiga
        checkAll(Exhaustive.enum<ReadingMode>()) { mode ->
            scalesFor(SessionPlanKind.SHORT, mode) shouldContainExactly
                listOf(FatigueScale.VISUAL, FatigueScale.MENTAL)
        }
    }

    "la completa pregunta las cuatro y la subvocalización: tiene palabra a palabra y grupos" {
        // la fila de una sesión con plan va en el modo ADAPTIVE, que no tiene familia: por el modo
        // saldrían cuatro, y la completa lee el par palabra a palabra y un bloque de grupos
        scalesFor(SessionPlanKind.FULL, ReadingMode.ADAPTIVE) shouldContainExactly
            four + FatigueScale.SUBVOCALIZATION
    }

    "la línea base pregunta las cuatro: lee sobre la página, y no hay subvocalización que preguntar" {
        scalesFor(SessionPlanKind.BASELINE, ReadingMode.ADAPTIVE) shouldContainExactly four
    }

    "en la corta la fila deja la dificultad y la concentración a null: no se preguntaron" {
        val form = FatigueUiState.Form(
            scales = scalesFor(SessionPlanKind.SHORT, ReadingMode.ADAPTIVE),
            ratings = mapOf(FatigueScale.VISUAL to 8, FatigueScale.MENTAL to 4),
        )
        withClue("con las dos que se piden basta: las otras no se preguntaron") { form.canSave.shouldBeTrue() }
        val report = form.toReport("s1", Instant.EPOCH, 0)

        report.visualFatigue shouldBe 8
        report.mentalFatigue shouldBe 4
        report.perceivedDifficulty.shouldBeNull()
        report.concentration.shouldBeNull()
        report.subvocalization.shouldBeNull()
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

    "tras un fallo al guardar, lo respondido sigue ahí y se puede volver a guardar" {
        // docs/07 §8: la acción que falla lo dice en pantalla, y no se pierde lo que se respondió
        val answered = FatigueUiState.Form(scales = four, ratings = four.associateWith { 4 })
        val failed = answered.copy(saving = false, saveFailed = true)
        failed.canSave.shouldBeTrue()
        failed.toReport("s1", Instant.EPOCH, 0).visualFatigue shouldBe 4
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
