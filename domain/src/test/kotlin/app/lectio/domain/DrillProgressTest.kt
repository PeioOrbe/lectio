package app.lectio.domain

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.DrillLevelVerdict
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * El nivel de un ejercicio sale de su historial con la regla del motor (docs/07 §4, docs/04 §8.1), y la
 * serie de umbrales solo junta lo comparable: el mismo nivel, el mismo método de distancia, los mismos
 * estímulos y lo que midió lo pedido.
 */
class DrillProgressTest : StringSpec({
    val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
    var minute = 0L

    /** Graba [pass] como una pasada libre y devuelve su fila. */
    suspend fun saved(pass: app.lectio.engine.drills.DrillPassResult): DrillResultRecord {
        minute++
        val clock = Clock.fixed(Instant.ofEpochSecond(minute * 60), ZoneOffset.UTC)
        val ids = IdSource { "r$minute" }
        return RecordDrillRun(FakeDrillRepository(), FakeSessionRepository(), ids, clock)(
            FinishedDrillRun(pass, Instant.ofEpochSecond(minute * 60 - 30), 1L, device),
        ).shouldNotBeNull()
    }

    "sin historial se empieza en el nivel 1" {
        DrillProgress.verdict(DrillType.NUMBER_FLASH, emptyList()) shouldBe
            DrillLevelVerdict(level = 1, advanced = false, stalled = false)
    }

    "una pasada que llega al corte de subida lleva al nivel siguiente" {
        // acertarlo todo lleva la escalera al extremo difícil: censurado ahí, que alcanza el corte
        val best = saved(DrillRuns.run(DrillType.NUMBER_FLASH))
        best.censoredAtHardEnd.shouldBeTrue()
        DrillProgress.outcomeOf(best).reachesAdvance.shouldBeTrue()
        val verdict = DrillProgress.verdict(DrillType.NUMBER_FLASH, listOf(best))
        verdict.level shouldBe 2
        verdict.advanced.shouldBeTrue()
        // el historial de otro ejercicio no cuenta
        DrillProgress.verdict(DrillType.LETTER_FLASH, listOf(best)).level shouldBe 1
    }

    "dos pasadas seguidas por debajo del 70 % detienen la progresión, y el nivel no baja" {
        val bad = saved(DrillRuns.run(DrillType.ODD_ONE_OUT) { DrillRuns.wrong(it.answer) })
        (bad.accuracy < 0.7).shouldBeTrue()
        DrillProgress.verdict(DrillType.ODD_ONE_OUT, listOf(bad)).stalled.shouldBeFalse()
        val again = saved(DrillRuns.run(DrillType.ODD_ONE_OUT, seed = 5L) { DrillRuns.wrong(it.answer) })
        val verdict = DrillProgress.verdict(DrillType.ODD_ONE_OUT, listOf(bad, again))
        verdict.stalled.shouldBeTrue()
        verdict.level shouldBe 1
    }

    "una fila sin un ensayo que mueva la escalera no deja tasa: ni detiene ni tapa una parada" {
        val bad = saved(DrillRuns.run(DrillType.ODD_ONE_OUT, seed = 21L) { DrillRuns.wrong(it.answer) })
        val again = saved(DrillRuns.run(DrillType.ODD_ONE_OUT, seed = 22L) { DrillRuns.wrong(it.answer) })
        // la pasada se cortó antes de su primer ensayo válido: los recuentos de la escalera son 0, y eso
        // se reconstruye como «sin medir», no como un 0 % (docs/00 P1)
        val noRate = again.copy(id = "sin", staircaseTrialCount = 0, staircaseCorrectCount = 0)
        DrillProgress.outcomeOf(noRate).staircaseAccuracy.shouldBeNull()
        DrillProgress.verdict(DrillType.ODD_ONE_OUT, listOf(noRate, noRate.copy(id = "sin2")))
            .stalled.shouldBeFalse()
        // y la parada que dejaron las dos anteriores sigue en pie: la ventana son las dos últimas medidas
        DrillProgress.verdict(DrillType.ODD_ONE_OUT, listOf(bad, again)).stalled.shouldBeTrue()
        DrillProgress.verdict(DrillType.ODD_ONE_OUT, listOf(bad, again, noRate)).stalled.shouldBeTrue()
    }

    "una pasada de campo visual que llega al corte sube de nivel aunque falle toda la izquierda" {
        // la derecha mueve la escalera y aquí se resuelve hasta 5°, por encima del corte de 4°; la izquierda
        // va con la atención puesta a la derecha y se falla entera: es otra condición (docs/10 §117b). El
        // acierto de la pasada mezcla las dos y cae por debajo del 70 %; la tasa de la escalera, no
        fun field(seed: Long) = DrillRuns.run(DrillType.VISUAL_FIELD, seed = seed) { trial ->
            if (trial.side == Side.RIGHT && trial.parameterValue <= 5.0) {
                trial.answer.expected
            } else {
                DrillRuns.wrong(trial.answer)
            }
        }
        val first = saved(field(11L))
        val second = saved(field(12L))
        listOf(first, second).forAll { pass ->
            withClue("el acierto de la pasada entera queda por debajo del corte del 70 %") {
                (pass.accuracy < 0.70).shouldBeTrue()
            }
            withClue("la tasa de los ensayos que mueven la escalera, no: converge al 80 %") {
                (checkNotNull(DrillProgress.outcomeOf(pass).staircaseAccuracy) >= 0.70).shouldBeTrue()
            }
        }
        DrillProgress.outcomeOf(second).reachesAdvance.shouldBeTrue()
        val verdict = DrillProgress.verdict(DrillType.VISUAL_FIELD, listOf(first, second))
        verdict.stalled.shouldBeFalse()
        verdict.advanced.shouldBeTrue()
        verdict.level shouldBe 2
    }

    "una pasada con el periodo de fotograma equivocado no sube a nadie, y el nivel es el más alto alcanzado" {
        val best = saved(DrillRuns.run(DrillType.NUMBER_FLASH))
        DrillProgress.verdict(DrillType.NUMBER_FLASH, listOf(best.copy(timingValid = false))).level shouldBe 1
        val atTwo = best.copy(id = "x", level = 2, timingValid = false)
        DrillProgress.verdict(DrillType.NUMBER_FLASH, listOf(best, atTwo)).level shouldBe 2
    }

    "una configuración que no se puede leer no llega al corte" {
        val best = saved(DrillRuns.run(DrillType.NUMBER_FLASH))
        val broken = best.copy(configJson = "{", censoredAtHardEnd = false)
        DrillProgress.outcomeOf(broken).reachesAdvance.shouldBeFalse()
        DrillProgress.configOf(broken).shouldBeNull()
    }

    "el umbral guardado vuelve con su unidad y su censura; una unidad desconocida, a nada" {
        val best = saved(DrillRuns.run(DrillType.ODD_ONE_OUT))
        val threshold = DrillProgress.thresholdOf(best).shouldNotBeNull()
        threshold.unit shouldBe ParameterUnit.FRAMES
        threshold.censoring shouldBe Censoring.AT_FLOOR
        threshold.millis shouldBe best.thresholdMillis
        DrillProgress.thresholdOf(best.copy(thresholdUnit = "PARSECS")).shouldBeNull()
    }

    "la serie junta el mismo ejercicio, nivel y método, y solo lo que midió lo pedido" {
        val a = saved(DrillRuns.run(DrillType.VISUAL_FIELD))
        val b = saved(DrillRuns.run(DrillType.VISUAL_FIELD, seed = 3L))
        val otherLevel = a.copy(id = "l2", level = 2)
        val otherMethod = a.copy(id = "cam", eyeDistanceMethod = EyeDistanceMethod.FRONT_CAMERA)
        val invalid = b.copy(id = "inv", timingValid = false)
        val flagged = b.copy(id = "flg", stopReason = "TOO_MANY_FLAGGED")
        DrillProgress.series(listOf(a, otherLevel, otherMethod, b, invalid, flagged), b).map { it.id } shouldBe
            listOf(a.id, b.id)
    }

    "una pasada hecha con otros estímulos queda fuera de la serie, y una de otra versión que no los cambió, no" {
        // la versión 2 de los generadores cambió las falsas del campo visual: sus umbrales de la 1 son de otra tarea
        val field = saved(DrillRuns.run(DrillType.VISUAL_FIELD))
        val fieldV1 = field.copy(id = "v1", configJson = withGeneratorVersion(field, 1))
        DrillProgress.series(listOf(fieldV1, field), field).map { it.id } shouldBe listOf(field.id)
        // y al revés: la referencia manda, y se compara siempre consigo misma
        DrillProgress.series(listOf(fieldV1, field), fieldV1).map { it.id } shouldBe listOf(fieldV1.id)
        // el flash de números no cambió en la 2: su serie sigue entera
        val numbers = saved(DrillRuns.run(DrillType.NUMBER_FLASH))
        val numbersV1 = numbers.copy(id = "n1", configJson = withGeneratorVersion(numbers, 1))
        DrillProgress.series(listOf(numbersV1, numbers), numbers).map { it.id } shouldBe
            listOf(numbersV1.id, numbers.id)
        // una configuración que no se puede leer no se compara con nadie, salvo consigo misma
        val broken = field.copy(id = "broken", configJson = "{")
        DrillProgress.series(listOf(broken, field), field).map { it.id } shouldBe listOf(field.id)
        DrillProgress.series(listOf(broken, field), broken).map { it.id } shouldBe listOf(broken.id)
    }

    "en las columnas el método de distancia no parte la serie: su umbral es un ritmo, no unos grados" {
        // con la distancia en Ajustes la pasada guarda su método; sin ella, ninguno. Los ms por salto son los mismos
        val withDistance = saved(DrillRuns.run(DrillType.COLUMN_SWITCH))
        withDistance.eyeDistanceMethod shouldBe EyeDistanceMethod.USER_ENTERED
        val without = saved(DrillRuns.run(DrillType.COLUMN_SWITCH, seed = 4L, geometry = null))
        without.eyeDistanceMethod.shouldBeNull()
        DrillProgress.series(listOf(without, withDistance), withDistance).map { it.id } shouldBe
            listOf(without.id, withDistance.id)
        // en el campo visual, en cambio, sí: sus grados dependen de la distancia y de cómo se obtuvo
        val field = saved(DrillRuns.run(DrillType.VISUAL_FIELD))
        val fieldCamera = field.copy(id = "cam", eyeDistanceMethod = EyeDistanceMethod.FRONT_CAMERA)
        DrillProgress.series(listOf(field, fieldCamera), fieldCamera).map { it.id } shouldBe listOf("cam")
    }
}) {
    private companion object {
        /** El `configJson` de [record] como si la pasada fuera de la versión [version] de los generadores. */
        fun withGeneratorVersion(
            record: DrillResultRecord,
            version: Int,
        ): String = DrillConfig.fromJson(record.configJson).copy(generatorVersion = version).toJson()
    }
}
