package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * La tabla de los cinco experimentos base de docs/08 §3, valor a valor, y los invariantes que un
 * experimento tiene que cumplir para poder preregistrarse (docs/08 §2). [TABLE] es la tabla entera: un
 * identificador nuevo que no esté en ella rompe el test, para que nadie añada un experimento sin decidir
 * con qué compara, cuántas sesiones pide y si se puede ejecutar.
 */
class ExperimentCatalogTest : StringSpec({

    "los cinco están una vez cada uno, en el orden de docs/08 §3, y templateOf los devuelve todos" {
        ExperimentCatalog.ALL.map { it.id } shouldContainExactly ExperimentId.entries
        ExperimentId.entries.forEach { id ->
            withClue(id) { ExperimentCatalog.templateOf(id).id shouldBe id }
        }
        withClue("la lista explícita y el `when` tienen que decir lo mismo") {
            ExperimentCatalog.ALL shouldContainExactly ExperimentId.entries.map { ExperimentCatalog.templateOf(it) }
        }
    }

    "cada experimento es el de la tabla de docs/08 §3, campo a campo" {
        TABLE.keys shouldContainExactlyInAnyOrder ExperimentId.entries
        TABLE.forEach { (id, expected) ->
            val template = ExperimentCatalog.templateOf(id)
            withClue(id) {
                template.arms shouldContainExactly expected.arms
                template.design shouldBe expected.design
                template.defaultSessionsPerArm shouldBe expected.sessionsPerArm
                template.suggestedPrediction shouldBe expected.prediction
                template.availability shouldBe expected.availability
            }
        }
    }

    // docs/10 §176d: los dos experimentos de la v1. C se retiró el 26-09-2026 porque no tiene fuente de
    // datos y E espera a que el corpus dé de sí; A no es un experimento preregistrado.
    "solo B y D se pueden ejecutar hoy" {
        val runnable = ExperimentCatalog.ALL.filter { it.availability == ExperimentAvailability.RUNNABLE }
        runnable.map { it.id } shouldContainExactly
            listOf(ExperimentId.B_RSVP_VS_CONVENTIONAL, ExperimentId.D_CHUNKED_VS_WORD_BY_WORD)
    }

    "un experimento ejecutable compara dos brazos distintos y tiene diseño" {
        ExperimentCatalog.ALL.filter { it.availability == ExperimentAvailability.RUNNABLE }.forEach { template ->
            withClue(template.id) {
                template.design.shouldNotBeNull()
                template.arms.size shouldBe 2
                withClue("comparar un modo consigo mismo no compara nada") {
                    template.arms.distinct().size shouldBe template.arms.size
                }
            }
        }
    }

    // Un brazo es un modo de lectura, y un experimento mide leer con comprensión: los de abajo no valen.
    // Los tres primeros no leen un texto —el ejercicio de campo visual, la prueba de comprensión sobre un
    // texto ya leído y la sesión compuesta, cuyos pasos llevan cada uno su modo—; SPEED_TEST sí lee, pero
    // es la prueba de velocidad **sin preguntas** (docs/07 §3), así que como brazo pondría un WPM en el
    // informe sin comprensión al lado (CLAUDE.md, regla 2); y SKIMMING se lee en diagonal a propósito y su
    // medida es «tiempo hasta localizar información», no comprensión (docs/01 §3, docs/10 §171). COMFORT
    // (fase 11) es la lectura en páginas del lector cómodo: a gusto, sin preguntas y fuera de la medida.
    "ningún brazo repite modo ni es un modo que no lee un texto con comprensión" {
        val nonReadingModes = listOf(
            ReadingMode.PERIPHERAL_DRILL,
            ReadingMode.COMPREHENSION_TEST,
            ReadingMode.ADAPTIVE,
            ReadingMode.SPEED_TEST,
            ReadingMode.SKIMMING,
            ReadingMode.COMFORT,
        )
        ExperimentCatalog.ALL.forEach { template ->
            withClue(template.id) {
                template.arms.distinct().size shouldBe template.arms.size
                nonReadingModes.forEach { mode -> template.arms shouldNotContain mode }
            }
        }
    }

    "la predicción sugerida se puede comprobar contra sus propios brazos" {
        ExperimentCatalog.ALL.forEach { template ->
            val prediction = template.suggestedPrediction ?: return@forEach
            val arms = template.arms.map { it.name }
            withClue(template.id) {
                prediction.coherentWith(arms) shouldBe true
                withClue("una diferencia mínima negativa no se puede comprobar") {
                    (prediction.minimumDifference >= 0.0) shouldBe true
                }
                when (prediction.direction) {
                    PredictionDirection.NO_DIFFERENCE -> prediction.favoredArm.shouldBeNull()
                    PredictionDirection.FAVORS_ARM -> {
                        val favored = prediction.favoredArm
                        favored.shouldNotBeNull()
                        arms shouldContain favored
                    }
                }
            }
        }
    }

    // El número que más cuidado pide de toda la capa: es una conjetura 🟦 del orden del ejemplo de
    // docs/08 §2, no una cifra medida, y quien preregistra la puede cambiar. Si alguien la sube, la
    // predicción negativa se cumple más fácilmente y dice menos.
    "los 20,0 WPM efectivos de B y C son la misma conjetura, sin brazo favorecido" {
        val expected = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.NO_DIFFERENCE,
            favoredArm = null,
            minimumDifference = 20.0,
        )
        listOf(ExperimentId.B_RSVP_VS_CONVENTIONAL, ExperimentId.C_ORP_ON_VS_OFF).forEach { id ->
            withClue(id) { ExperimentCatalog.templateOf(id).suggestedPrediction shouldBe expected }
        }
        withClue("docs/08 §3 deja D y E abiertas: la predicción la escribe quien preregistra") {
            ExperimentCatalog.templateOf(ExperimentId.D_CHUNKED_VS_WORD_BY_WORD).suggestedPrediction.shouldBeNull()
            ExperimentCatalog.templateOf(ExperimentId.E_FIXATIONS_VS_CONVENTIONAL).suggestedPrediction.shouldBeNull()
        }
        ExperimentCatalog.CONJECTURED_EFFECTIVE_WPM_DIFFERENCE shouldBe 20.0
    }

    // A no se preregistra: es la línea base de docs/07 §6.2, y una referencia no tiene hipótesis que
    // bloquear ni brazo contra el que comparar. Tampoco sesiones por brazo: la línea base es UNA sesión
    // de seis pasos que lee dos textos, así que ni un 2 ni un 12 dirían la verdad.
    "la línea base no tiene diseño, ni predicción, ni sesiones por brazo" {
        val baseline = ExperimentCatalog.templateOf(ExperimentId.A_BASELINE)
        baseline.availability shouldBe ExperimentAvailability.BASELINE
        baseline.design.shouldBeNull()
        baseline.suggestedPrediction.shouldBeNull()
        baseline.arms shouldContainExactly listOf(ReadingMode.CONVENTIONAL)
        baseline.defaultSessionsPerArm.shouldBeNull()
    }

    "las 12 sesiones por condición de docs/10 §130b son las de los cuatro que se preregistran" {
        ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM shouldBe 12
        ExperimentCatalog.ALL
            .filter { it.availability != ExperimentAvailability.BASELINE }
            .forEach { withClue(it.id) { it.defaultSessionsPerArm shouldBe 12 } }
    }
})

/** Lo que dice de un experimento la tabla de docs/08 §3, con la disponibilidad de docs/10 §176d. */
private data class Expected(
    val arms: List<ReadingMode>,
    val design: ExperimentDesign?,
    val sessionsPerArm: Int?,
    val prediction: PredictedOutcome?,
    val availability: ExperimentAvailability,
)

/** La predicción negativa de B y de C, escrita aquí con su número y no leída del catálogo. */
private val NEGATIVE = PredictedOutcome(
    metric = ExperimentMetric.EFFECTIVE_WPM,
    direction = PredictionDirection.NO_DIFFERENCE,
    favoredArm = null,
    minimumDifference = 20.0,
)

private val COUNTERBALANCED = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED

private val TABLE = mapOf(
    ExperimentId.A_BASELINE to Expected(
        arms = listOf(ReadingMode.CONVENTIONAL),
        design = null,
        sessionsPerArm = null,
        prediction = null,
        availability = ExperimentAvailability.BASELINE,
    ),
    ExperimentId.B_RSVP_VS_CONVENTIONAL to Expected(
        arms = listOf(ReadingMode.RSVP, ReadingMode.CONVENTIONAL),
        design = COUNTERBALANCED,
        sessionsPerArm = 12,
        prediction = NEGATIVE,
        availability = ExperimentAvailability.RUNNABLE,
    ),
    ExperimentId.C_ORP_ON_VS_OFF to Expected(
        arms = listOf(ReadingMode.RSVP_ORP, ReadingMode.RSVP),
        design = COUNTERBALANCED,
        sessionsPerArm = 12,
        prediction = NEGATIVE,
        availability = ExperimentAvailability.NO_DATA_SOURCE,
    ),
    ExperimentId.D_CHUNKED_VS_WORD_BY_WORD to Expected(
        arms = listOf(ReadingMode.CHUNKED, ReadingMode.RSVP),
        design = COUNTERBALANCED,
        sessionsPerArm = 12,
        prediction = null,
        availability = ExperimentAvailability.RUNNABLE,
    ),
    ExperimentId.E_FIXATIONS_VS_CONVENTIONAL to Expected(
        arms = listOf(ReadingMode.GUIDED_FIXATIONS, ReadingMode.CONVENTIONAL),
        design = COUNTERBALANCED,
        sessionsPerArm = 12,
        prediction = null,
        availability = ExperimentAvailability.PRECONFIGURED,
    ),
)
