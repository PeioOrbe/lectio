package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.DrillLevelRule
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.PassOutcome
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.random.Random

/**
 * La subida de nivel con los valores por defecto (docs/04 §8.1), con observadores simulados como los
 * de [ConvergenceTest]. Cuando se subía solo con el umbral censurado en el extremo difícil de la
 * rejilla —un fotograma, doce cifras, ocho palabras—, no subía nadie: con esas curvas, la tasa de
 * acierto en ese extremo es la del azar en siete de los ocho ejercicios. Ahora el corte cae entre el
 * adulto conjeturado, que no lo alcanza, y un observador dos casillas mejor que el corte —dos
 * fotogramas de 60 Hz en las exposiciones y el ritmo, dos elementos en las cantidades, un grado en
 * el campo visual—, que lo alcanza casi siempre y sube en pocas pasadas.
 */
class LevelProgressionTest : StringSpec({
    val frame = Fixtures.frameNanosOf(60)
    val quarter = 0.25
    val half = 0.5

    fun result(
        type: DrillType,
        seed: Int,
        ease: (Double) -> Double,
    ): DrillPassResult {
        val pass = DrillPass(DrillConfig.defaultFor(type, 1, Fixtures.PHONE), seed * 31L, Fixtures.POOL, frame)
        val observer = Observer(random = Random(seed), ease = ease)
        while (true) {
            val trial = pass.nextTrial() ?: break
            pass.submit(trial, Fixtures.present(trial).second, observer.answer(trial), 600L)
        }
        return pass.result()
    }

    /** El adulto conjeturado de [ConvergenceTest]. */
    val adult = mapOf(
        DrillType.ODD_ONE_OUT to Observer.weibullFrames(80.0, 3.0, frame),
        DrillType.TARGET_DETECTION to Observer.weibullFrames(120.0, 3.0, frame),
        DrillType.NUMBER_FLASH to Observer.decreasing(6.5, 0.6),
        DrillType.LETTER_FLASH to Observer.decreasing(5.5, 0.6),
        DrillType.COUNTING to Observer.decreasing(11.0, 1.5),
        DrillType.WORD_GROUP_FLASH to Observer.decreasing(4.0, 0.6),
        DrillType.VISUAL_FIELD to Observer.decreasing(4.0, 0.8),
        DrillType.COLUMN_SWITCH to Observer.weibullFrames(250.0, 2.5, frame),
        // docs/04 §8.2–§8.3: el 80 % en 200 ms la frase y en 300 ms cada elemento de la serie
        DrillType.AGREEMENT to Observer.weibullAtFrames(200e6 / frame, 3.0, frame, half),
        DrillType.SCATTERED_SERIES to Observer.weibullAtFrames(300e6 / frame, 2.5, frame, quarter),
    )

    /** Dos casillas mejor que el corte de su ejercicio. */
    fun trained(type: DrillType): (Double) -> Double {
        val cut = DrillConfig.defaultAdvanceAt(type)
        val twoFrames = 2 * frame / 1e6
        return when (type) {
            DrillType.ODD_ONE_OUT, DrillType.TARGET_DETECTION ->
                Observer.weibullAtFrames((cut - twoFrames) * 1e6 / frame, 3.0, frame, quarter)
            DrillType.COLUMN_SWITCH, DrillType.SCATTERED_SERIES ->
                Observer.weibullAtFrames((cut - twoFrames) * 1e6 / frame, 2.5, frame, quarter)
            DrillType.AGREEMENT -> Observer.weibullAtFrames((cut - twoFrames) * 1e6 / frame, 3.0, frame, half)
            DrillType.NUMBER_FLASH, DrillType.LETTER_FLASH, DrillType.WORD_GROUP_FLASH ->
                Observer.decreasingAt(cut + 2, 0.6, 0.0)
            DrillType.COUNTING -> Observer.decreasingAt(cut + 2, 1.5, quarter)
            DrillType.VISUAL_FIELD -> Observer.decreasingAt(cut + 1.0, 0.8, quarter)
        }
    }

    "el adulto conjeturado no llega al corte; quien está dos casillas más allá, casi siempre" {
        DrillType.entries.forAll { type ->
            val adultReaches = (1..100).count { result(type, it, adult.getValue(type)).reachesAdvance }
            val trainedReaches = (1..100).count { result(type, it, trained(type)).reachesAdvance }
            withClue("$type: el adulto llega en $adultReaches pasadas de 100, el entrenado en $trainedReaches") {
                adultReaches shouldBeLessThanOrEqual 5
                trainedReaches shouldBeGreaterThanOrEqual 70
            }
        }
    }

    /**
     * Una pasada del campo visual con la conjetura de docs/04 §8.1 🟦: los ensayos de la derecha los
     * responde el observador de siempre y los de la izquierda salen **al azar**, porque van con la atención
     * puesta a la derecha. El [Observer] no mira el lado, así que esta es la única forma de reproducir en el
     * repositorio la pasada que motivó leer la parada en la tasa de la escalera.
     */
    fun fieldWithChanceLeft(
        seed: Int,
        ease: (Double) -> Double,
    ): DrillPassResult {
        val config = DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 1, Fixtures.PHONE)
        val pass = DrillPass(config, seed * 31L, Fixtures.POOL, frame)
        val observer = Observer(random = Random(seed), ease = ease)
        val guessing = Random(seed + 1_000)
        while (true) {
            val trial = pass.nextTrial() ?: break
            val given = if (trial.side == Side.LEFT) {
                val spec = trial.answer
                if (guessing.nextDouble() < spec.guessRate) spec.expected else Fixtures.wrongAnswer(spec)
            } else {
                observer.answer(trial)
            }
            pass.submit(trial, Fixtures.present(trial).second, given, 600L)
        }
        return pass.result()
    }

    "con la izquierda al azar, el acierto de la pasada cae por debajo del 70 % y la tasa de la escalera no" {
        // la premisa del cambio de la parada (docs/04 §8.1): con la conjetura 🟦 de que la izquierda se
        // acierta cerca del azar, la media de los dos lados queda por debajo del corte en una pasada normal
        val ease = adult.getValue(DrillType.VISUAL_FIELD)
        val mixed = (1..60).map { fieldWithChanceLeft(it, ease) }
        val passRate = mixed.map { it.accuracy }.average()
        val staircaseRate = mixed.mapNotNull { it.staircaseAccuracy }.average()
        withClue("acierto de pasada $passRate, tasa de escalera $staircaseRate") {
            (passRate in 0.63..0.73).shouldBeTrue()
            (staircaseRate in 0.78..0.88).shouldBeTrue()
        }
        // y el mismo observador a los dos lados no baja del corte: lo que detenía era la mezcla, no la tarea
        val symmetric = (1..60).map { result(DrillType.VISUAL_FIELD, it, ease) }
        val symmetricRate = symmetric.map { it.accuracy }.average()
        withClue("con el observador simétrico el acierto de pasada es $symmetricRate") {
            (symmetricRate > 0.80).shouldBeTrue()
        }
    }

    "con los valores por defecto se sube: el entrenado pasa del nivel 1 al 2 en tres pasadas como mucho" {
        DrillType.entries.forAll { type ->
            val outcomes = ArrayList<PassOutcome>()
            var level = 1
            while (level == 1 && outcomes.size < 3) {
                outcomes += result(type, 100 + outcomes.size, trained(type)).levelOutcome()
                level = DrillLevelRule.evaluate(1, DrillLevels.count(type), outcomes).level
            }
            withClue("$type tras ${outcomes.size} pasadas") { level shouldBe 2 }
        }
    }
})
