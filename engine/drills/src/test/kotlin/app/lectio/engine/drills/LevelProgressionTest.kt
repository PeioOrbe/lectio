package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.levels.DrillLevelRule
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.PassOutcome
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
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
    )

    /** Dos casillas mejor que el corte de su ejercicio. */
    fun trained(type: DrillType): (Double) -> Double {
        val cut = DrillConfig.defaultAdvanceAt(type)
        val twoFrames = 2 * frame / 1e6
        return when (type) {
            DrillType.ODD_ONE_OUT, DrillType.TARGET_DETECTION ->
                Observer.weibullAtFrames((cut - twoFrames) * 1e6 / frame, 3.0, frame, quarter)
            DrillType.COLUMN_SWITCH -> Observer.weibullAtFrames((cut - twoFrames) * 1e6 / frame, 2.5, frame, quarter)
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
