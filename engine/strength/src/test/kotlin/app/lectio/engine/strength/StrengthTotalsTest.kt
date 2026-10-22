package app.lectio.engine.strength

import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.repRecord
import app.lectio.engine.strength.StrengthFixtures.session
import app.lectio.engine.strength.StrengthFixtures.set
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * Los totales del panel, fila a fila (encargo §3): qué series cuentan, el tonelaje —completo, incompleto, sin
 * analizar o ninguno, nunca un número menor—, la mejor serie, el descanso medio y las reps completas.
 */
class StrengthTotalsTest : StringSpec({
    val squat = StrengthExercise.SQUAT
    val bench = StrengthExercise.BENCH_PRESS
    val pullUp = StrengthExercise.PULL_UP
    val definitive = session()
    val provisional = session(registryState = StrengthRegistryState.PROVISIONAL)

    "cuenta una serie con ejercicio en la que ni el ejercicio ni las reps están sin confirmar" {
        StrengthTotals.counts(set(0)).shouldBeTrue()
        StrengthTotals.counts(set(0, exerciseOrigin = FieldOrigin.CONFIRMED)).shouldBeTrue()
        StrengthTotals.counts(set(0, repCountOrigin = FieldOrigin.CORRECTED)).shouldBeTrue()
        StrengthTotals.counts(set(0, exercise = null)).shouldBeFalse()
        StrengthTotals.counts(set(0, exerciseOrigin = FieldOrigin.UNCONFIRMED)).shouldBeFalse()
        StrengthTotals.counts(set(0, repCountOrigin = FieldOrigin.UNCONFIRMED)).shouldBeFalse()
        // la carga no decide si cuenta: con la carga sin medir, sus reps cuentan igual
        StrengthTotals.counts(set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED)).shouldBeTrue()
    }

    "no era una serie la que se quedó sin ejercicio porque el usuario lo corrigió; una sin clasificar sí lo es" {
        StrengthTotals.isNotASet(set(0, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED)).shouldBeTrue()
        StrengthTotals.isNotASet(set(0, exercise = null)).shouldBeFalse()
        StrengthTotals.isNotASet(set(0, exercise = null, exerciseOrigin = FieldOrigin.UNCONFIRMED)).shouldBeFalse()
        StrengthTotals.isNotASet(set(0, exerciseOrigin = FieldOrigin.CORRECTED)).shouldBeFalse()
    }

    "el tonelaje es la suma de carga por reps: la barra vacía cuenta, y las dominadas con el peso vigente" {
        val sets = listOf(
            set(0, exercise = squat, loadKg = 60.0, repCount = 5),
            set(1, exercise = bench, loadKg = 20.0, repCount = 10),
            set(2, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT, repCount = 8),
            set(3, exercise = squat, loadKg = 70.0, loadOrigin = LoadOrigin.CORRECTED, repCount = 3),
        )
        StrengthTotals.tonnage(definitive, sets, null, 80.0) shouldBe Tonnage.Complete(kg = 1350.0)
        StrengthTotals.tonnage(definitive, sets, squat, 80.0) shouldBe Tonnage.Complete(kg = 510.0)
        StrengthTotals.tonnage(definitive, sets, bench, 80.0) shouldBe Tonnage.Complete(kg = 200.0)
        StrengthTotals.tonnage(definitive, sets, pullUp, 80.0) shouldBe Tonnage.Complete(kg = 640.0)
    }

    "una arrastrada con número cuenta como sabida; sin él, lo deja incompleto, como una sin medir (capa C2a)" {
        val read = set(0, loadKg = 80.0)
        val carried = set(1, loadKg = 80.0, loadOrigin = LoadOrigin.CARRIED)
        val waiting = set(2, loadKg = null, loadOrigin = LoadOrigin.CARRIED)
        StrengthTotals.tonnage(definitive, listOf(read, carried), squat, null) shouldBe Tonnage.Complete(kg = 800.0)
        StrengthTotals.tonnage(definitive, listOf(read, carried, waiting), squat, null) shouldBe
            Tonnage.Incomplete(missingSets = 1)
        StrengthTotals.bestSet(listOf(waiting, carried.copy(loadKg = 90.0))) { null }?.id shouldBe carried.id
    }

    "una carga sin medir lo deja incompleto, no menor" {
        val sets = listOf(
            set(0, loadKg = 60.0),
            set(1, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED),
            set(2, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED),
        )
        StrengthTotals.tonnage(definitive, sets, squat, 80.0) shouldBe Tonnage.Incomplete(missingSets = 2)
    }

    "dominadas sin peso corporal vigente: incompletas, y la sentadilla de esa sesión no se entera" {
        val pullUps = set(1, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT)
        val sets = listOf(set(0, loadKg = 60.0), pullUps)
        StrengthTotals.tonnage(definitive, sets, null, null) shouldBe Tonnage.Incomplete(missingSets = 1)
        StrengthTotals.tonnage(definitive, sets, pullUp, null) shouldBe Tonnage.Incomplete(missingSets = 1)
        StrengthTotals.tonnage(definitive, sets, squat, null) shouldBe Tonnage.Complete(kg = 300.0)
    }

    "una carga que dice estar leída y no está apuntada, o que no es un número, tampoco se sabe" {
        val unwritten = set(0, loadKg = null, loadOrigin = LoadOrigin.DETECTED)
        val broken = set(1, loadKg = Double.NaN, loadOrigin = LoadOrigin.CONFIRMED)
        StrengthTotals.tonnage(definitive, listOf(unwritten, broken), null, 80.0) shouldBe
            Tonnage.Incomplete(missingSets = 2)
    }

    "una serie sin confirmar no entra, y deja incompleto lo que la habría contado" {
        val unconfirmedReps = set(1, loadKg = 100.0, repCountOrigin = FieldOrigin.UNCONFIRMED)
        val sets = listOf(set(0, loadKg = 60.0), unconfirmedReps)
        StrengthTotals.tonnage(definitive, sets, squat, 80.0) shouldBe Tonnage.Incomplete(missingSets = 1)
        StrengthTotals.tonnage(definitive, sets, null, 80.0) shouldBe Tonnage.Incomplete(missingSets = 1)
        // una banca sin confirmar podría ser una sentadilla: también deja incompleta la sentadilla
        val unsureBench = set(1, exercise = bench, loadKg = 20.0, exerciseOrigin = FieldOrigin.UNCONFIRMED)
        val withBench = listOf(set(0, loadKg = 60.0), unsureBench)
        StrengthTotals.tonnage(definitive, withBench, squat, 80.0) shouldBe Tonnage.Incomplete(missingSets = 1)
        StrengthTotals.tonnage(definitive, withBench, bench, 80.0) shouldBe Tonnage.Incomplete(missingSets = 1)
    }

    "con un ejercicio, una serie sin clasificar podría ser de ese; una de otro ejercicio seguro, no" {
        val unclassified = set(1, exercise = null, loadKg = 40.0)
        StrengthTotals.tonnage(definitive, listOf(set(0, loadKg = 60.0), unclassified), squat, 80.0) shouldBe
            Tonnage.Incomplete(missingSets = 1)
        StrengthTotals.tonnage(definitive, listOf(set(0, loadKg = 60.0), unclassified), bench, 80.0) shouldBe
            Tonnage.Incomplete(missingSets = 1)
        val sure = listOf(set(0, loadKg = 60.0), set(1, exercise = bench, loadKg = 20.0, repCount = 10))
        StrengthTotals.tonnage(definitive, sure, squat, 80.0) shouldBe Tonnage.Complete(kg = 300.0)
    }

    "una serie que no lo era no cuenta ni deja nada incompleto" {
        val notASet = set(1, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED, loadKg = null)
        val sets = listOf(set(0, loadKg = 60.0), notASet.copy(loadOrigin = LoadOrigin.UNMEASURED))
        StrengthTotals.tonnage(definitive, sets, null, 80.0) shouldBe Tonnage.Complete(kg = 300.0)
        StrengthTotals.tonnage(definitive, sets, squat, 80.0) shouldBe Tonnage.Complete(kg = 300.0)
    }

    "una sesión provisional no da un número: con series, incompleto aunque todas cuenten; sin ellas, sin analizar" {
        val sets = listOf(set(0, loadKg = 60.0), set(1, exercise = bench, loadKg = 20.0))
        StrengthTotals.tonnage(provisional, sets, null, 80.0) shouldBe Tonnage.Incomplete(missingSets = 0)
        // aunque no tenga ninguna del ejercicio: la pasada definitiva todavía puede encontrar una
        StrengthTotals.tonnage(provisional, sets, pullUp, 80.0) shouldBe Tonnage.Incomplete(missingSets = 0)
        val unmeasured = set(2, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED)
        StrengthTotals.tonnage(provisional, sets + unmeasured, squat, 80.0) shouldBe
            Tonnage.Incomplete(missingSets = 1)
        StrengthTotals.tonnage(provisional, emptyList(), null, 80.0) shouldBe Tonnage.NotAnalyzed
        val notASet = set(0, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED)
        StrengthTotals.tonnage(provisional, listOf(notASet), squat, 80.0) shouldBe Tonnage.NotAnalyzed
    }

    "una sesión definitiva sin ninguna serie que pueda entrar no tiene tonelaje: que no es uno de 0" {
        StrengthTotals.tonnage(definitive, emptyList(), null, 80.0) shouldBe Tonnage.NoSets
        val benchOnly = listOf(set(0, exercise = bench, loadKg = 20.0))
        StrengthTotals.tonnage(definitive, benchOnly, squat, 80.0) shouldBe Tonnage.NoSets
        val notASet = set(0, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED)
        StrengthTotals.tonnage(definitive, listOf(notASet), null, 80.0) shouldBe Tonnage.NoSets
    }

    "solo entran las series de la sesión" {
        val elsewhere = set(1, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED, sessionId = "otra")
        StrengthTotals.tonnage(definitive, listOf(set(0, loadKg = 60.0), elsewhere), squat, 80.0) shouldBe
            Tonnage.Complete(kg = 300.0)
        StrengthTotals.tonnage(definitive, listOf(elsewhere), squat, 80.0) shouldBe Tonnage.NoSets
    }

    "la mejor serie es la de más carga" {
        val sets = listOf(
            set(0, loadKg = 60.0, repCount = 5),
            set(1, loadKg = 80.0, repCount = 3),
            set(2, loadKg = 70.0),
        )
        StrengthTotals.bestSet(sets) { null } shouldBe sets[1]
    }

    "con la misma carga, la de más reps; con las mismas, la primera de la sesión" {
        val sets = listOf(
            set(2, loadKg = 80.0, repCount = 5),
            set(0, loadKg = 80.0, repCount = 3),
            set(1, loadKg = 80.0, repCount = 5),
        )
        StrengthTotals.bestSet(sets) { null } shouldBe sets[2]
    }

    "las dominadas compiten con el peso corporal vigente; sin él, no" {
        val sets = listOf(
            set(0, exercise = squat, loadKg = 60.0, repCount = 5),
            set(1, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT, repCount = 6),
        )
        StrengthTotals.bestSet(sets) { 80.0 } shouldBe sets[1]
        StrengthTotals.bestSet(sets) { null } shouldBe sets[0]
    }

    "cada serie compite con el peso corporal de su sesión, y solo se pregunta por el de las dominadas" {
        val sets = listOf(
            set(0, exercise = squat, loadKg = 75.0, repCount = 5, sessionId = "a"),
            set(1, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT, sessionId = "a"),
            set(
                0,
                exercise = pullUp,
                loadKg = null,
                loadOrigin = LoadOrigin.BODY_WEIGHT,
                repCount = 3,
                sessionId = "b",
            ),
        )
        val weights = mapOf("a" to 70.0, "b" to 80.0)
        val asked = mutableListOf<String>()
        StrengthTotals.bestSet(sets) { set -> weights[set.sessionId].also { asked += set.id } } shouldBe sets[2]
        asked.sorted() shouldBe listOf("a-1", "b-0")
        // sin peso en la sesión b, sus dominadas no tienen carga, y las de a pesan menos que la sentadilla
        StrengthTotals.bestSet(sets) { set -> weights[set.sessionId].takeIf { set.sessionId == "a" } } shouldBe sets[0]
    }

    "una serie de 0 reps no puede ser la mejor: no se levantó nada, aunque cuente y lleve la carga más alta" {
        // Se sacó la barra con 120 kg, no subió y las reps se contestaron «0»: esos 120 kg son justo los que no se
        // levantaron. La mejor es el 100 × 5, y el tonelaje no cambia, porque 0 × 120 suma 0.
        val lifeless = set(0, loadKg = 120.0, repCount = 0, repCountOrigin = FieldOrigin.CORRECTED)
        val lifted = set(1, loadKg = 100.0, repCount = 5)
        StrengthTotals.counts(lifeless).shouldBeTrue()
        StrengthTotals.bestSet(listOf(lifeless, lifted)) { null } shouldBe lifted
        StrengthTotals.bestSet(listOf(lifeless)) { null }.shouldBeNull()
        val pullUps = set(2, exercise = pullUp, loadKg = null, loadOrigin = LoadOrigin.BODY_WEIGHT, repCount = 0)
        StrengthTotals.bestSet(listOf(pullUps)) { 80.0 }.shouldBeNull()
        StrengthTotals.tonnage(definitive, listOf(lifeless, lifted), squat, 80.0) shouldBe Tonnage.Complete(kg = 500.0)
    }

    "una serie sin carga conocida o que no cuenta no puede ser la mejor" {
        val sets = listOf(
            set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED),
            set(1, loadKg = 200.0, exerciseOrigin = FieldOrigin.UNCONFIRMED),
        )
        StrengthTotals.bestSet(sets) { 80.0 }.shouldBeNull()
        StrengthTotals.bestSet(emptyList()) { 80.0 }.shouldBeNull()
    }

    "el descanso medio es el de las series adyacentes del mismo ejercicio que cuentan" {
        val sets = listOf(
            set(0, startMicros = 0, endMicros = 30 * SECOND),
            set(1, startMicros = 120 * SECOND, endMicros = 150 * SECOND),
            set(2, startMicros = 270 * SECOND, endMicros = 300 * SECOND),
        )
        StrengthTotals.meanRestMicros(sets, null) shouldBe 105 * SECOND
        // el orden es el de la sesión, no el de la lista
        StrengthTotals.meanRestMicros(sets.reversed(), null) shouldBe 105 * SECOND
    }

    "con un ejercicio, solo las parejas de ese ejercicio; sin él, las de todos" {
        val sets = listOf(
            set(0, exercise = squat, startMicros = 0, endMicros = 30 * SECOND),
            set(1, exercise = squat, startMicros = 120 * SECOND, endMicros = 150 * SECOND),
            set(2, exercise = bench, startMicros = 270 * SECOND, endMicros = 300 * SECOND),
            set(3, exercise = bench, startMicros = 400 * SECOND, endMicros = 430 * SECOND),
        )
        StrengthTotals.meanRestMicros(sets, squat) shouldBe 90 * SECOND
        StrengthTotals.meanRestMicros(sets, bench) shouldBe 100 * SECOND
        StrengthTotals.meanRestMicros(sets, pullUp).shouldBeNull()
        StrengthTotals.meanRestMicros(sets, null) shouldBe 95 * SECOND
        // una sentadilla sin confirmar en medio corta la pareja de la banca aunque se pida solo la banca
        val unsure = set(4, exercise = squat, startMicros = 500 * SECOND, repCountOrigin = FieldOrigin.UNCONFIRMED)
        val split = sets + unsure + set(5, exercise = bench, startMicros = 600 * SECOND, endMicros = 630 * SECOND)
        StrengthTotals.meanRestMicros(split, bench) shouldBe 100 * SECOND
    }

    "el paso de un ejercicio a otro no es un descanso" {
        val sets = listOf(
            set(0, exercise = squat, startMicros = 0, endMicros = 30 * SECOND),
            set(1, exercise = bench, startMicros = 120 * SECOND, endMicros = 150 * SECOND),
            set(2, exercise = bench, startMicros = 240 * SECOND, endMicros = 270 * SECOND),
        )
        StrengthTotals.meanRestMicros(sets, null) shouldBe 90 * SECOND
    }

    "una serie sin confirmar en medio corta la pareja: nunca hay un descanso de la 1 a la 3" {
        fun around(middle: StrengthSetRecord) = listOf(
            set(0, startMicros = 0, endMicros = 30 * SECOND),
            middle,
            set(2, startMicros = 200 * SECOND, endMicros = 230 * SECOND),
        )
        val middles = listOf(
            set(1, startMicros = 100 * SECOND, repCountOrigin = FieldOrigin.UNCONFIRMED),
            set(1, startMicros = 100 * SECOND, exerciseOrigin = FieldOrigin.UNCONFIRMED),
            set(1, startMicros = 100 * SECOND, exercise = null),
        )
        middles.forEach { middle ->
            withClue(middle) { StrengthTotals.meanRestMicros(around(middle), null).shouldBeNull() }
        }
        StrengthTotals.meanRestMicros(emptyList(), null).shouldBeNull()
    }

    "una que no lo era se quita antes de emparejar, así que no corta la pareja" {
        val sets = listOf(
            set(0, startMicros = 0, endMicros = 30 * SECOND),
            set(1, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED, startMicros = 60 * SECOND),
            set(2, startMicros = 120 * SECOND, endMicros = 150 * SECOND),
        )
        StrengthTotals.meanRestMicros(sets, null) shouldBe 90 * SECOND
    }

    "series de sesiones distintas no se emparejan, y la media se redondea hacia abajo" {
        val sets = listOf(
            set(0, startMicros = 0, endMicros = 10, sessionId = "a"),
            set(1, startMicros = 11, endMicros = 20, sessionId = "a"),
            set(0, startMicros = 0, endMicros = 10, sessionId = "b"),
            set(1, startMicros = 12, endMicros = 20, sessionId = "b"),
        )
        // 1 µs en una y 2 µs en la otra: 1,5 µs, que se queda en 1
        StrengthTotals.meanRestMicros(sets, null) shouldBe 1L
        StrengthTotals.meanRestMicros(listOf(sets[0], sets[3]), null).shouldBeNull()
    }

    "cuántas completas: las dos marcas en verdadero" {
        val reps = listOf(
            repRecord(bottomReached = true, topReached = true),
            repRecord(bottomReached = true, topReached = false),
            repRecord(bottomReached = false, topReached = true),
            repRecord(bottomReached = true, topReached = true),
        )
        StrengthTotals.fullRangeCount(set(0, repCount = 4), reps) shouldBe 2
    }

    "con una marca sin medir no se dice cuántas fueron completas" {
        val reps = listOf(
            repRecord(bottomReached = true, topReached = true),
            repRecord(bottomReached = null, topReached = true),
        )
        StrengthTotals.fullRangeCount(set(0, repCount = 2), reps).shouldBeNull()
        val oneTop = listOf(repRecord(bottomReached = true, topReached = null))
        StrengthTotals.fullRangeCount(set(0, repCount = 1), oneTop).shouldBeNull()
    }

    "una serie corregida de 5 a 6 reps no puede decir «4 completas» de 6 con las marcas de 5" {
        val reps = List(5) { repRecord(bottomReached = true, topReached = it != 0) }
        StrengthTotals.fullRangeCount(set(0, repCount = 5), reps) shouldBe 4
        StrengthTotals.fullRangeCount(set(0, repCount = 6, repCountOrigin = FieldOrigin.CORRECTED), reps).shouldBeNull()
    }

    "sin reps, ninguna completa; y las reps de otra serie se rechazan" {
        StrengthTotals.fullRangeCount(set(0, repCount = 0), emptyList()) shouldBe 0
        val elsewhere = listOf(repRecord(bottomReached = true, topReached = true, setId = "s1-9"))
        shouldThrow<IllegalArgumentException> { StrengthTotals.fullRangeCount(set(0, repCount = 1), elsewhere) }
    }
})
