package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.DrillStaircase
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.drills.stimulus.FieldStimulus
import app.lectio.engine.drills.trial.TrialRun
import app.lectio.engine.drills.trial.TrialTiming
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/** Una pasada entera: los ensayos marcados, la parada, el resultado con todos sus campos y la semilla. */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class DrillPassTest : StringSpec({
    val frame60 = Fixtures.frameNanosOf(60)

    fun pass(
        type: DrillType,
        seed: Long = 20_260_923L,
        level: Int = 1,
        frame: Long = frame60,
        edit: (DrillConfig) -> DrillConfig = { it },
    ) = DrillPass(edit(DrillConfig.defaultFor(type, level, Fixtures.PHONE)), seed, Fixtures.POOL, frame)

    /** Responde bien los ensayos pares y mal los impares, con vsync perfecto. */
    fun DrillPass.runAlternating(): DrillPassResult {
        while (true) {
            val trial = nextTrial() ?: break
            val (_, timing) = Fixtures.present(trial)
            val given = if (trial.index % 2 == 0) trial.answer.expected else Fixtures.wrongAnswer(trial.answer)
            submit(trial, timing, given, 400L + trial.index)
        }
        return result()
    }

    "un ensayo marcado no mueve la escalera y el siguiente va al mismo valor con otro estímulo" {
        val pass = pass(DrillType.ODD_ONE_OUT)
        val first = pass.nextTrial()!!
        pass.nextTrial() shouldBe first // hasta que se responde, el mismo
        val t = first.timeline
        // se pierde el fotograma que enseña el estímulo
        val (_, timing) = Fixtures.present(first) { k ->
            Fixtures.START + (if (k >= t.fixationFrames) k + 1 else k) * t.frameNanos
        }
        timing.flagged.shouldBeTrue()
        val record = pass.submit(first, timing, first.answer.expected, 300L)
        record.flagged.shouldBeTrue()
        record.flagReason shouldBe "STIMULUS_DURATION"
        val second = pass.nextTrial()!!
        second.index shouldBe 1
        second.parameterValue shouldBe first.parameterValue
        second.description shouldNotBe first.description
        pass.currentValue shouldBe first.parameterValue
        // uno bueno sí la mueve: un acierto en fotogramas de exposición la endurece (menos fotogramas)
        pass.submit(second, Fixtures.present(second).second, second.answer.expected, 300L)
        (pass.currentValue <= second.parameterValue).shouldBeTrue()
    }

    "solo se responde al ensayo pendiente" {
        val pass = pass(DrillType.NUMBER_FLASH)
        val trial = pass.nextTrial()!!
        val timing = Fixtures.present(trial).second
        pass.submit(trial, timing, trial.answer.expected, 100L)
        shouldThrow<IllegalStateException> { pass.submit(trial, timing, trial.answer.expected, 100L) }
        val next = pass.nextTrial()!!
        shouldThrow<IllegalArgumentException> { pass.submit(next, timing, null, -1L) }
    }

    "el resultado lleva todos los campos de drill_result y drill_trial" {
        val result = pass(DrillType.ODD_ONE_OUT).runAlternating()
        result.drillType shouldBe DrillType.ODD_ONE_OUT
        result.level shouldBe 1
        result.seed shouldBe 20_260_923L
        result.wordPoolId shouldBe "es-prueba-v1"
        DrillConfig.fromJson(result.configJson) shouldBe
            DrillConfig.defaultFor(DrillType.ODD_ONE_OUT, 1, Fixtures.PHONE)
        result.frameNanos shouldBe frame60
        result.fixationFrames shouldBe 30
        result.maskFrames shouldBe 6
        result.trialCount shouldBe result.trials.size
        result.flaggedCount shouldBe 0
        val counted = result.trials.filter { !it.flagged }
        result.correctCount shouldBe counted.count { it.isCorrect }
        result.accuracy shouldBe (result.correctCount.toDouble() / counted.size plusOrMinus 1e-12)
        withClue("sin lados, todos los ensayos que cuentan mueven la escalera: las dos tasas son la misma") {
            result.staircaseTrialCount shouldBe counted.size
            result.staircaseCorrectCount shouldBe result.correctCount
            result.staircaseAccuracy shouldBe result.accuracy
        }
        result.meanResponseMillis shouldBe (counted.map { it.responseMillis }.average() plusOrMinus 1e-9)
        result.thresholdUnit shouldBe "FRAMES"
        result.threshold.unit shouldBe ParameterUnit.FRAMES
        result.timingValid.shouldBeTrue()
        result.framePeriod.medianIntervalNanos shouldBe frame60
        result.eccentricityDeg.shouldBeNull()
        result.eyeDistanceCm.shouldBeNull() // el elemento distinto no usa la geometría
        result.stopReason shouldBe StopReason.MAX_REVERSALS
        // la alternancia es una reversión por ensayo: 16 reversiones, 17 ensayos
        result.trialCount shouldBe 17
        result.thresholdEstimate.shouldNotBeNull()
        result.thresholdMillis!! shouldBe (result.thresholdEstimate!! * frame60 / 1e6 plusOrMinus 1e-9)
        result.reachesAdvance shouldBe
            DrillConfig.fromJson(result.configJson).reachesAdvance(result.threshold)
        result.levelOutcome().let {
            it.level shouldBe 1
            it.accuracy shouldBe result.accuracy
            it.staircaseAccuracy shouldBe result.staircaseAccuracy
            it.reachesAdvance shouldBe result.reachesAdvance
            it.timingValid.shouldBeTrue()
            it.tooManyFlagged.shouldBeFalse()
            it.counts.shouldBeTrue()
        }
        result.trials.forAll { record ->
            record.stimulus.startsWith("words=").shouldBeTrue()
            record.plannedStimulusFrames shouldBe record.parameterValue.toInt()
            record.shownStimulusFrames shouldBe record.plannedStimulusFrames
            record.stimulusNanos shouldBe record.plannedStimulusFrames * frame60
            record.maskNanos shouldBe 6 * frame60
            record.flagged.shouldBeFalse()
            record.flagReason.shouldBeNull()
            record.side.shouldBeNull()
            record.eccentricityDeg.shouldBeNull()
            record.drivesStaircase.shouldBeTrue()
        }
        result.trials.map { it.trialIndex } shouldBe result.trials.indices.toList()
    }

    "una pasada termina por ensayos, por reversiones, por marcados o porque la paran" {
        pass(DrillType.NUMBER_FLASH) { it.copy(staircase = it.staircase.copy(maxTrials = 5)) }.let { pass ->
            repeat(5) {
                val trial = pass.nextTrial()!!
                pass.submit(trial, Fixtures.present(trial).second, trial.answer.expected, 100L)
            }
            pass.isFinished.shouldBeTrue()
            pass.nextTrial().shouldBeNull()
            pass.result().stopReason shouldBe StopReason.MAX_TRIALS
        }
        pass(DrillType.NUMBER_FLASH) { it.copy(staircase = it.staircase.copy(maxFlaggedTrials = 3)) }.let { pass ->
            repeat(3) {
                val trial = pass.nextTrial()!!
                val run = trial.newRun()
                run.onFrame(0L)
                run.pause() // el segundo plano
                pass.submit(trial, run.evaluate(), null, 0L)
            }
            pass.result().let {
                it.stopReason shouldBe StopReason.TOO_MANY_FLAGGED
                it.flaggedCount shouldBe 3
                it.trials.forAll { record ->
                    record.flagReason shouldBe
                        "PAUSED,INTERRUPTED,STIMULUS_NOT_SHOWN,SHORT_MASK"
                }
                it.accuracy shouldBe 0.0
                withClue("sin un solo ensayo que cuente, la tasa de la escalera no es un cero: no hay tasa") {
                    it.staircaseTrialCount shouldBe 0
                    it.staircaseAccuracy.shouldBeNull()
                    it.levelOutcome().staircaseAccuracy.shouldBeNull()
                }
                it.meanResponseMillis shouldBe 0.0
                it.thresholdEstimate.shouldBeNull()
                withClue("sin fijaciones enteras no hay periodo que afirmar") { it.timingValid.shouldBeFalse() }
                it.levelOutcome().tooManyFlagged.shouldBeTrue()
                it.levelOutcome().counts.shouldBeFalse()
            }
        }
        // se para al llegar al máximo de marcados, y solo un marcado lo alcanza: con 1, los buenos siguen
        pass(DrillType.NUMBER_FLASH) { it.copy(staircase = it.staircase.copy(maxFlaggedTrials = 1)) }.let { pass ->
            repeat(3) {
                val trial = pass.nextTrial()!!
                pass.submit(trial, Fixtures.present(trial).second, trial.answer.expected, 100L)
            }
            pass.isFinished.shouldBeFalse()
            val trial = pass.nextTrial()!!
            val run = trial.newRun()
            run.onFrame(0L)
            pass.submit(trial, run.evaluate(), null, 0L) // abandonado a mitad: marcado
            pass.stopReason shouldBe StopReason.TOO_MANY_FLAGGED
            pass.result().flaggedCount shouldBe 1
        }
        withClue("sin admitir ningún marcado, la pasada acabaría con el primer ensayo, fuera bueno o no") {
            shouldThrow<IllegalArgumentException> {
                DrillConfig.defaultFor(DrillType.NUMBER_FLASH).staircase.copy(maxFlaggedTrials = 0)
            }
        }
        pass(DrillType.COUNTING).let { pass ->
            val trial = pass.nextTrial()!!
            pass.submit(trial, Fixtures.present(trial).second, trial.answer.expected, 900L)
            pass.nextTrial()
            pass.stop()
            pass.nextTrial().shouldBeNull()
            pass.result().let {
                it.stopReason shouldBe StopReason.STOPPED_EARLY
                it.trialCount shouldBe 1 // el pendiente se descarta
            }
        }
    }

    "los aciertos, la tasa y el tiempo de respuesta dejan fuera los ensayos marcados, aunque se acertaran" {
        val pass = pass(DrillType.ODD_ONE_OUT)
        while (true) {
            val trial = pass.nextTrial() ?: break
            val t = trial.timeline
            if (trial.index % 3 == 0) {
                // se pierde el fotograma que enseña el estímulo: marcado, y aun así se acierta, despacio
                val (_, timing) = Fixtures.present(trial) { k ->
                    Fixtures.START + (if (k >= t.fixationFrames) k + 1 else k) * t.frameNanos
                }
                timing.flagged.shouldBeTrue()
                pass.submit(trial, timing, trial.answer.expected, 2_000L)
            } else {
                val given = if (trial.index % 3 == 1) trial.answer.expected else Fixtures.wrongAnswer(trial.answer)
                pass.submit(trial, Fixtures.present(trial).second, given, 300L)
            }
        }
        val result = pass.result()
        val counted = result.trials.filter { !it.flagged }
        withClue("hay marcados acertados que distinguen las dos cuentas") {
            result.trials.count { it.flagged && it.isCorrect } shouldBeInRange 1..result.trialCount
        }
        result.flaggedCount shouldBe result.trials.count { it.flagged }
        result.correctCount shouldBe counted.count { it.isCorrect }
        result.accuracy shouldBe (counted.count { it.isCorrect }.toDouble() / counted.size plusOrMinus 1e-12)
        result.meanResponseMillis shouldBe (300.0 plusOrMinus 1e-9)
        result.levelOutcome().accuracy shouldBe result.accuracy
    }

    "en el campo visual, los aciertos y la tasa son de los dos lados; la escalera, solo de la derecha" {
        val pass = pass(DrillType.VISUAL_FIELD)
        val staircaseAnswers = ArrayList<Boolean>()
        repeat(40) {
            val trial = pass.nextTrial() ?: return@repeat
            // la izquierda, todo mal y deprisa; la derecha, cuatro de cada cinco bien y despacio
            val right = trial.side == Side.RIGHT
            val hit = right && trial.index % 5 != 4
            val given = if (hit) trial.answer.expected else Fixtures.wrongAnswer(trial.answer)
            pass.submit(trial, Fixtures.present(trial).second, given, if (right) 600L else 200L)
            if (right) staircaseAnswers += hit
        }
        val result = pass.result()
        val rights = result.trials.filter { it.side == "RIGHT" }
        val lefts = result.trials.filter { it.side == "LEFT" }
        lefts.size shouldBeInRange 1..result.trialCount
        withClue("la izquierda, toda fallada, distingue la cuenta de los dos lados de la de la derecha sola") {
            lefts.none { it.isCorrect }.shouldBeTrue()
        }
        // docs/fase-6-diseno.md §2.1: los aciertos de todos los no marcados, entre trialCount − flaggedCount
        result.correctCount shouldBe rights.count { it.isCorrect }
        result.accuracy shouldBe
            (result.correctCount.toDouble() / (result.trialCount - result.flaggedCount) plusOrMinus 1e-12)
        (result.accuracy < rights.count { it.isCorrect }.toDouble() / rights.size).shouldBeTrue()
        result.meanResponseMillis shouldBe
            ((rights.size * 600.0 + lefts.size * 200.0) / result.trialCount plusOrMinus 1e-9)
        result.levelOutcome().accuracy shouldBe result.accuracy
        // la tasa de la escalera es solo de la derecha: la que lee la regla de parada (docs/04 §8)
        result.staircaseTrialCount shouldBe rights.count { !it.flagged }
        result.staircaseCorrectCount shouldBe rights.count { !it.flagged && it.isCorrect }
        result.staircaseAccuracy shouldBe
            (rights.count { it.isCorrect }.toDouble() / rights.size plusOrMinus 1e-12)
        withClue("con la izquierda fallada, la tasa de la escalera queda por encima del acierto de la pasada") {
            (checkNotNull(result.staircaseAccuracy) > result.accuracy).shouldBeTrue()
        }
        result.levelOutcome().staircaseAccuracy shouldBe result.staircaseAccuracy
        withClue("la escalera sigue siendo solo de la derecha: la misma que sin ningún ensayo a la izquierda") {
            val alone = DrillStaircase(pass.staircaseParams)
            staircaseAnswers.forEach { alone.record(it) }
            pass.currentValue shouldBe alone.value
            result.threshold.value shouldBe alone.estimate().value
        }
    }

    "si el display va al doble de lo declarado, la pasada no vale aunque ningún ensayo se marque" {
        val pass = pass(DrillType.WORD_GROUP_FLASH)
        repeat(10) {
            val trial = pass.nextTrial()!!
            // un display a 120 Hz que se declaró de 60: los fotogramas llegan cada 8,3 ms
            val (_, timing) = Fixtures.present(trial) { k -> Fixtures.START + k * frame60 / 2 }
            withClue(timing) { timing.flagged.shouldBeFalse() }
            pass.submit(trial, timing, trial.answer.expected, 500L)
        }
        pass.result().let {
            it.flaggedCount shouldBe 0
            it.timingValid.shouldBeFalse()
            it.framePeriod.medianIntervalNanos shouldBe frame60 / 2
        }
    }

    "el campo visual: tres de cada cuatro a la derecha, y los de la izquierda no mueven la escalera" {
        val pass = pass(DrillType.VISUAL_FIELD)
        val floor = pass.staircaseParams.floor
        val ceiling = pass.staircaseParams.ceiling
        val sides = ArrayList<Side>()
        var rights = 0
        var lefts = 0
        repeat(40) {
            val trial = pass.nextTrial() ?: return@repeat
            sides += trial.side!!
            val before = pass.currentValue
            if (trial.side == Side.LEFT) {
                // un fallo facilita al menos una casilla (el paso mínimo es un cuarto y un fallo pesa
                // cuatro): si moviera la escalera, el valor presentado cambiaría, salvo en el suelo
                withClue("la escalera está lejos de los extremos antes del ensayo ${trial.index}") {
                    (before > floor && before < ceiling).shouldBeTrue()
                }
                pass.submit(trial, Fixtures.present(trial).second, Fixtures.wrongAnswer(trial.answer), 500L)
                trial.drivesStaircase.shouldBeFalse()
                pass.currentValue shouldBe before
                trial.eccentricityDeg!! shouldBeLessThanOrEqual 2.31
                lefts++
            } else {
                // cuatro de cada cinco a la derecha: la escalera oscila entre el suelo y el tope
                val given = if (rights % 5 == 4) Fixtures.wrongAnswer(trial.answer) else trial.answer.expected
                pass.submit(trial, Fixtures.present(trial).second, given, 500L)
                rights++
            }
        }
        lefts shouldBeInRange 5..15
        sides.chunked(4).filter { it.size == 4 }.forAll { block -> block.count { it == Side.LEFT } shouldBe 1 }
        pass.result().let {
            it.eccentricityDeg shouldBe 5.5 // el tope de la pantalla
            it.eyeDistanceCm shouldBe 35.0
            it.trials.map { record -> record.side }.toSet() shouldBe setOf("LEFT", "RIGHT")
            it.thresholdUnit shouldBe "DEGREES"
            it.thresholdMillis.shouldBeNull()
        }
    }

    "con la escalera en el tope, los ensayos de la izquierda siguen cabiendo en la pantalla" {
        val geometry = Fixtures.PHONE
        val pass = pass(DrillType.VISUAL_FIELD)
        val lefts = ArrayList<DrillTrial>()
        repeat(60) {
            val trial = pass.nextTrial() ?: return@repeat
            if (trial.side == Side.LEFT) lefts += trial
            // todo bien: la escalera de la derecha sube hasta el tope (5,5°), muy por encima de lo que
            // cabe a la izquierda (unos 2,3°)
            pass.submit(trial, Fixtures.present(trial).second, trial.answer.expected, 500L)
        }
        pass.currentValue shouldBe pass.staircaseParams.ceiling
        withClue("los de la izquierda llegan a su tope, no al de la derecha") {
            lefts.maxOf { it.eccentricityDeg!! } shouldBe 2.0
        }
        lefts.forAll { trial ->
            val stimulus = trial.stimulus as FieldStimulus
            stimulus.words.forAll { word ->
                val half = geometry.wordWidthPx(word.text.length) / 2
                withClue("«${word.text}» a ${word.offsetPx} px del punto, en el ensayo ${trial.index}") {
                    (geometry.fixationXPx + word.offsetPx - half >= geometry.marginPx - 1e-6).shouldBeTrue()
                    (geometry.fixationXPx + word.offsetPx + half <= geometry.widthPx - geometry.marginPx + 1e-6)
                        .shouldBeTrue()
                }
            }
        }
    }

    "un vector fijo: los lados del campo visual con la semilla 42, y el hueco de la izquierda cambia de sitio" {
        // si cambia, cambian los lados —y con ellos los estímulos y la escalera— de todas las
        // semillas guardadas: se sube GENERATOR_VERSION
        val pass = pass(DrillType.VISUAL_FIELD, seed = 42L)
        val sides = List(40) {
            val trial = pass.nextTrial()!!
            pass.submit(trial, Fixtures.present(trial).second, trial.answer.expected, 500L)
            trial.side!!
        }
        sides.take(16).joinToString("") { it.name.take(1) } shouldBe "RRRLRRRLLRRRLRRR"
        val leftSlots = sides.chunked(4).map { block -> block.indexOf(Side.LEFT) }
        withClue("hueco de la izquierda en cada tanda: $leftSlots") {
            leftSlots.forAll { it shouldBeInRange 0..3 }
            leftSlots.toSet().size shouldBeInRange 2..4 // no es periódico: la izquierda no se anticipa
        }
    }

    "las columnas guardan su separación en grados y su ritmo en milisegundos por salto" {
        val result = pass(DrillType.COLUMN_SWITCH).runAlternating()
        result.eccentricityDeg!! shouldBe (Fixtures.PHONE.subtendedDegrees(0.40 * (1_080 - 48)) plusOrMinus 1e-9)
        result.eyeDistanceCm shouldBe 35.0
        result.thresholdUnit shouldBe "FRAMES"
        result.thresholdMillis.shouldNotBeNull()
        result.trials.first().plannedStimulusFrames shouldBe 10 * 18 // diez saltos de 300 ms
    }

    "misma semilla y mismas respuestas, misma pasada; otra semilla, otros estímulos" {
        checkAll(PropTestConfig(iterations = 10), Arb.long()) { seed ->
            DrillType.entries.forAll { type ->
                val a = pass(type, seed).runAlternating()
                val b = pass(type, seed).runAlternating()
                a shouldBe b
                val other = pass(type, seed + 1).runAlternating()
                other.trials.map { it.stimulus } shouldNotBe a.trials.map { it.stimulus }
            }
        }
    }

    "con fotogramas perdidos al azar, ningún ensayo que cuenta tuvo una exposición distinta de la pedida" {
        checkAll(PropTestConfig(iterations = 40), Arb.long()) { seed ->
            val random = Random(seed)
            val pass = pass(DrillType.COUNTING, seed)
            while (true) {
                val trial = pass.nextTrial() ?: break
                val (_, timing) = Fixtures.present(trial) { k ->
                    // uno de cada diez fotogramas llega un periodo tarde
                    Fixtures.START + (k + if (random.nextInt(10) == 0) 1 else 0) * trial.timeline.frameNanos
                }
                pass.submit(trial, timing, if (random.nextBoolean()) trial.answer.expected else null, 700L)
            }
            val result = pass.result()
            result.trials.filter { !it.flagged }.forAll { it.shownStimulusFrames shouldBe it.plannedStimulusFrames }
            result.trials.filter { it.flagged }.forAll { it.flagReason.shouldNotBeNull() }
            result.flaggedCount shouldBeInRange 0..result.trialCount
        }
    }

    "una pasada que se queda contra el tope da un umbral censurado, no un número" {
        val pass = pass(DrillType.WORD_GROUP_FLASH)
        while (true) {
            val trial = pass.nextTrial() ?: break
            pass.submit(trial, Fixtures.present(trial).second, trial.answer.expected, 300L)
        }
        pass.result().let {
            it.threshold.censoring shouldBe Censoring.AT_CEILING
            it.threshold.censoredAtHardEnd.shouldBeTrue()
            it.thresholdEstimate shouldBe 8.0
            it.reachesAdvance.shouldBeTrue() // «≥ 8 palabras»: más allá del corte de 4
            it.levelOutcome().reachesAdvance.shouldBeTrue()
            it.accuracy shouldBe 1.0
        }
    }

    "el ensayo en marcha sale del ensayo por presentar" {
        val trial = pass(DrillType.LETTER_FLASH).nextTrial()!!
        val run: TrialRun = trial.newRun()
        run.timeline shouldBe trial.timeline
        (trial.newRun() !== run).shouldBeTrue()
        trial.isCorrect(trial.answer.expected.lowercase()).shouldBeTrue()
        val timing: TrialTiming = Fixtures.present(trial).second
        timing.plannedStimulusFrames shouldBe 9
    }
})
