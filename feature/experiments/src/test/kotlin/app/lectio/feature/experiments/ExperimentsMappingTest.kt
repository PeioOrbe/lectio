package app.lectio.feature.experiments

import app.lectio.core.model.ExperimentAvailability
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ReadingMode
import app.lectio.domain.DoneTransferTest
import app.lectio.domain.TransferProbe
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Lo que la lista de experimentos enseña del catálogo, de lo ya preregistrado y de la ronda de
 * transferencia (docs/08 §2–§4). Los números de las pruebas de transferencia salen de
 * `TransferSchedule` y no de aquí: lo que se comprueba es que se le pregunta a él.
 */
class ExperimentsMappingTest : StringSpec({

    "el catálogo trae los cinco en el orden de docs/08 §3, con las condiciones de cada uno" {
        val rows = ExperimentsMapping.catalog()
        rows.map { it.id } shouldContainExactly listOf(
            ExperimentId.A_BASELINE,
            ExperimentId.B_RSVP_VS_CONVENTIONAL,
            ExperimentId.C_ORP_ON_VS_OFF,
            ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
            ExperimentId.E_FIXATIONS_VS_CONVENTIONAL,
        )
        rows[1].arms shouldContainExactly listOf(ReadingMode.RSVP, ReadingMode.CONVENTIONAL)
        rows[3].arms shouldContainExactly listOf(ReadingMode.CHUNKED, ReadingMode.RSVP)
    }

    "la línea base no propone sesiones ni trozos: no se preregistra, se mide" {
        val baseline = ExperimentsMapping.catalog().first { it.id == ExperimentId.A_BASELINE }
        baseline.availability shouldBe ExperimentAvailability.BASELINE
        baseline.sessionsPerArm.shouldBeNull()
        withClue("sin dos condiciones que repartir no hay trozos que pedir") {
            baseline.segmentsNeeded.shouldBeNull()
        }
    }

    "un experimento ejecutable pide dos trozos por cada sesión de condición" {
        val row = ExperimentsMapping.catalog().first { it.id == ExperimentId.B_RSVP_VS_CONVENTIONAL }
        row.availability shouldBe ExperimentAvailability.RUNNABLE
        row.sessionsPerArm shouldBe ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM
        withClue("12 sesiones por condición y dos condiciones son 24 trozos (docs/08 §3.1)") {
            row.segmentsNeeded shouldBe ExperimentSamples.TOTAL_SLOTS
        }
    }

    "los dos que no se pueden empezar hoy lo dicen con su motivo, y no como un fallo" {
        val rows = ExperimentsMapping.catalog().associateBy { it.id }
        rows.getValue(ExperimentId.C_ORP_ON_VS_OFF).availability shouldBe ExperimentAvailability.NO_DATA_SOURCE
        rows.getValue(ExperimentId.E_FIXATIONS_VS_CONVENTIONAL).availability shouldBe
            ExperimentAvailability.PRECONFIGURED
    }

    "un experimento preregistrado cuenta las plazas cumplidas sobre las repartidas" {
        val row = ExperimentsMapping.run(ExperimentSamples.run(), ExperimentSamples.slots(done = 5))
        row.sessionsDone shouldBe 5
        row.sessionsPlanned shouldBe ExperimentSamples.TOTAL_SLOTS
        row.arms shouldContainExactly listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name)
        withClue("sin fecha de cierre sigue en curso") { row.closed.shouldBeFalse() }
    }

    "un experimento con fecha de cierre está cerrado" {
        val record = ExperimentSamples.run(endedAt = ExperimentSamples.AT)
        ExperimentsMapping.run(record, ExperimentSamples.slots(done = 24)).closed.shouldBeTrue()
    }

    "una ronda que se puede hacer entera cuenta sus lecturas y no dice que falte nada" {
        val card = ExperimentsMapping.transfer(ExperimentSamples.transferReady(readings = 2))
            .shouldBeInstanceOf<TransferCard.Due>()
        card.readings shouldBe 2
        card.missing.shouldBeNull()
    }

    "una ronda parcial separa lo que falta por su causa: la firma del corpus y el texto que no hay" {
        val plan = ExperimentSamples.transferReady(
            readings = 2,
            missing = listOf(
                ExperimentSamples.unsigned(TransferProbe.UNTRAINED_GENRE),
                ExperimentSamples.withoutText(TransferProbe.HARD_TEXT),
            ),
        )
        val card = ExperimentsMapping.transfer(plan).shouldBeInstanceOf<TransferCard.Due>()
        card.readings shouldBe 2
        val missing = card.missing.shouldNotBeNull()
        withClue("hay texto sin leer y lo que le falta es la firma") { missing.unsigned shouldBe 1 }
        withClue("no hay ningún texto que cumpla lo que pide") { missing.noText shouldBe 1 }
    }

    "una ronda que no se puede hacer dice qué falta, sin decir qué prueba es cada lectura" {
        val plan = ExperimentSamples.transferMissing(
            listOf(
                ExperimentSamples.unsigned(TransferProbe.RSVP_NEW_TEXT),
                ExperimentSamples.unsigned(TransferProbe.CONVENTIONAL_TEXT),
            ),
        )
        val card = ExperimentsMapping.transfer(plan).shouldBeInstanceOf<TransferCard.Missing>()
        card.missing.unsigned shouldBe 2
        card.missing.noText shouldBe 0
    }

    "sin ninguna sesión de entrenamiento, la primera ronda toca a las diez" {
        ExperimentsMapping.sessionsUntilNextRound(trainingSessions = 0, done = emptyList()) shouldBe 10
    }

    "con siete sesiones cerradas faltan tres, que es lo que dice el calendario" {
        ExperimentsMapping.sessionsUntilNextRound(trainingSessions = 7, done = emptyList()) shouldBe 3
    }

    "una ronda recién hecha no vuelve hasta su hito siguiente" {
        // las cuatro pruebas hechas en la sesión 20: las de cada 10 vuelven en la 30
        val done = TransferProbe.entries.map { DoneTransferTest(it, trainingSessionsBefore = 20) }
        ExperimentsMapping.sessionsUntilNextRound(trainingSessions = 20, done = done) shouldBe 10
        ExperimentsMapping.sessionsUntilNextRound(trainingSessions = 25, done = done) shouldBe 5
    }
})
