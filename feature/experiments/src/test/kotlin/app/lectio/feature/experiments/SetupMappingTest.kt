package app.lectio.feature.experiments

import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherentWith
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * El formulario del preregistro (docs/08 §2) y la predicción estructurada que sale de él (docs/09
 * G334). Lo que decide si el experimento entra es `PreregisterExperiment`: aquí se comprueba que lo
 * que se le pasa es lo que el formulario enseña, y que la predicción se puede comprobar contra sus
 * condiciones o se ve que no.
 */
class SetupMappingTest : StringSpec({

    val prefs = UserPreferences()
    fun formOf(id: ExperimentId) = SetupMapping.form(ExperimentCatalog.templateOf(id), prefs)

    "el formulario de B parte de la predicción sugerida: sin diferencia, velocidad efectiva y 20 WPM" {
        val form = formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL)
        form.arms shouldContainExactly listOf(ReadingMode.RSVP, ReadingMode.CONVENTIONAL)
        form.design shouldBe ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED
        form.sessionsPerArm shouldBe ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM
        form.prediction.metric shouldBe ExperimentMetric.EFFECTIVE_WPM
        form.prediction.direction shouldBe PredictionDirection.NO_DIFFERENCE
        withClue("sin diferencia no favorece a ninguna condición") { form.prediction.favoredArm.shouldBeNull() }
        SetupMapping.shownDifference(form.prediction.metric, form.prediction.differenceSteps) shouldBe 20
    }

    "el formulario de D llega sin dirección: docs/08 §3 deja su predicción abierta" {
        // Y abierta significa que **la escribe quien preregistra**. Proponer una dirección haría que el
        // informe enseñara luego como «tu predicción» algo que eligió la app, que es exactamente lo que
        // el preregistro existe para impedir (docs/08 §2).
        val form = formOf(ExperimentId.D_CHUNKED_VS_WORD_BY_WORD)
        form.prediction.direction.shouldBeNull()
        form.prediction.favoredArm.shouldBeNull()
        withClue("y sin dirección no se puede preregistrar: no hay nada que comprobar") {
            form.prediction.chosen.shouldBeFalse()
        }
    }

    "en cambio B llega con la suya, que es la que docs/08 §3 deriva de la literatura" {
        val form = formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL)
        form.prediction.direction shouldBe PredictionDirection.NO_DIFFERENCE
        form.prediction.favoredArm.shouldBeNull()
        form.prediction.chosen.shouldBeTrue()
    }

    "solo el experimento que agrupa pregunta por las palabras por fijación, y nunca una sola" {
        withClue("con una palabra por presentación no hay grupo (MissingChunkSize)") {
            formOf(ExperimentId.D_CHUNKED_VS_WORD_BY_WORD).chunkWordsPerFixation shouldBe 2
        }
        formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL).chunkWordsPerFixation.shouldBeNull()
    }

    "el WPM objetivo parte del de los ajustes, con sus límites y su paso" {
        val form = formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL)
        form.targetWpm shouldBe prefs.defaultWpm
        form.wpm.min shouldBe prefs.minWpm
        form.wpm.max shouldBe prefs.maxWpm
        form.wpm.step shouldBe prefs.wpmStep
    }

    "cambiar de medida cambia las unidades, así que la diferencia mínima vuelve a la de esa medida" {
        val prediction = formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL).prediction
        val comprehension = SetupMapping.withMetric(prediction, ExperimentMetric.COMPREHENSION_RAW)
        comprehension.metric shouldBe ExperimentMetric.COMPREHENSION_RAW
        withClue("diez puntos, que es como se elige") {
            SetupMapping.shownDifference(comprehension.metric, comprehension.differenceSteps) shouldBe 10
        }
        withClue("y un décimo, que es la escala 0..1 en que se guarda la comprensión (docs/10 §76b)") {
            SetupMapping.minimumDifference(comprehension.metric, comprehension.differenceSteps) shouldBe
                (0.10 plusOrMinus TOLERANCE)
        }
    }

    "sin diferencia no nombra condición, y a favor de una vuelve a proponer la primera" {
        val form = formOf(ExperimentId.D_CHUNKED_VS_WORD_BY_WORD)
        val none = SetupMapping.withDirection(form.prediction, PredictionDirection.NO_DIFFERENCE, form.arms)
        none.favoredArm.shouldBeNull()
        val back = SetupMapping.withDirection(none, PredictionDirection.FAVORS_ARM, form.arms)
        back.favoredArm shouldBe ReadingMode.CHUNKED
    }

    "la predicción que se guarda sale de la estructura, y la de B se puede comprobar" {
        val form = formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL)
        val prediction = SetupMapping.predictionOf(form)
        prediction.metric shouldBe ExperimentMetric.EFFECTIVE_WPM
        prediction.direction shouldBe PredictionDirection.NO_DIFFERENCE
        prediction.favoredArm.shouldBeNull()
        prediction.minimumDifference shouldBe
            (ExperimentCatalog.CONJECTURED_EFFECTIVE_WPM_DIFFERENCE plusOrMinus TOLERANCE)
        prediction.coherentWith(form.arms.map { it.name }).shouldBeTrue()
    }

    "a favor de una condición se guarda su nombre, y el informe lo lee en ese orden" {
        // Se elige, porque D llega sin dirección: es el camino que recorre quien preregistra D.
        val form = formOf(ExperimentId.D_CHUNKED_VS_WORD_BY_WORD)
        val chosen = form.copy(
            prediction = SetupMapping.withDirection(
                form.prediction,
                PredictionDirection.FAVORS_ARM,
                form.arms,
            ),
        )
        SetupMapping.predictionOf(chosen).favoredArm shouldBe ReadingMode.CHUNKED.name
    }

    "los retrocesos contra la lectura convencional se pueden elegir, y entonces no se pueden comprobar" {
        // El formulario no lo impide: quien decide es `PreregisterExperiment`, que devuelve
        // IncoherentPrediction con su frase. Esconder la opción escondería también el motivo.
        val form = formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL)
        val backtracks = form.copy(
            prediction = SetupMapping.withMetric(form.prediction, ExperimentMetric.BACKTRACKS_PER_100_WORDS),
        )
        SetupMapping.predictionOf(backtracks).coherentWith(form.arms.map { it.name }).shouldBeFalse()
    }

    "lo que se le pasa al caso de uso es el formulario tal cual: el nombre y la hipótesis, sin tocar" {
        val form = formOf(ExperimentId.B_RSVP_VS_CONVENTIONAL).copy(
            name = "¿Me sirve el RSVP?",
            hypothesis = "Entenderé lo mismo.",
            genre = TextGenre.NARRATIVA_SENCILLA,
            targetWpm = 400,
        )
        val new = SetupMapping.newExperiment(form)
        new.templateId shouldBe ExperimentId.B_RSVP_VS_CONVENTIONAL
        new.name shouldBe "¿Me sirve el RSVP?"
        new.hypothesis shouldBe "Entenderé lo mismo."
        new.genre shouldBe TextGenre.NARRATIVA_SENCILLA
        new.targetWpm shouldBe 400
        new.sessionsPerArm shouldBe ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM
        new.chunkWordsPerFixation.shouldBeNull()
    }

    "la diferencia mínima se guarda en pasos y no en su valor, para que las unidades no se acumulen mal" {
        SetupMapping.stepsOf(ExperimentMetric.EFFECTIVE_WPM, 20.0) shouldBe 4
        SetupMapping.stepsOf(ExperimentMetric.COMPREHENSION_RAW, 0.10) shouldBe 10
        SetupMapping.stepsOf(ExperimentMetric.VISUAL_FATIGUE, 3.0) shouldBe 3
    }

    "los pasos de la diferencia se quedan dentro de lo que el control puede enseñar" {
        SetupMapping.stepsOf(ExperimentMetric.EFFECTIVE_WPM, 0.0) shouldBe SetupMapping.MIN_DIFFERENCE_STEPS
        SetupMapping.stepsOf(ExperimentMetric.EFFECTIVE_WPM, 10_000.0) shouldBe SetupMapping.MAX_DIFFERENCE_STEPS
    }
}) {
    private companion object {
        /** Los dobles se comparan con tolerancia: un centésimo no es exacto en binario. */
        const val TOLERANCE = 1e-9
    }
}
