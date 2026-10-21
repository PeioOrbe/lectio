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
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll

/**
 * Los totales como propiedades (encargo §3, docs/00 P1): un tonelaje con algo sin medir o sin confirmar que podía
 * contar es «incompleto» y nunca un número menor, una sesión provisional no da nunca un número, lo que no era una
 * serie o es de otra sesión no mueve nada, la mejor serie no tiene ninguna mejor que ella, y el descanso medio y las
 * completas no dicen más de lo que se midió.
 */
class StrengthTotalsProperties : StringSpec({
    val definitive = session()
    val provisional = session(registryState = StrengthRegistryState.PROVISIONAL)
    val bodyWeightKg = 80.0
    val settled = listOf(FieldOrigin.DETECTED, FieldOrigin.CONFIRMED, FieldOrigin.CORRECTED)
    val written = listOf(LoadOrigin.DETECTED, LoadOrigin.CONFIRMED, LoadOrigin.CORRECTED)

    // Una sesión cualquiera: series en orden, de los tres ejercicios o sin clasificar —y alguna que no lo era—, con
    // cualquier origen, también sin confirmar, y cualquier carga: leída, sin medir, la del peso corporal, o leída y
    // sin apuntar (una de ocho).
    val sessions = arbitrary { rs ->
        var cursor = 0L
        List(rs.random.nextInt(0, 10)) { index ->
            val origin = LoadOrigin.entries.random(rs.random)
            val measured = origin != LoadOrigin.UNMEASURED && origin != LoadOrigin.BODY_WEIGHT
            val start = cursor + rs.random.nextLong(0, 300 * SECOND)
            cursor = start + rs.random.nextLong(0, 60 * SECOND)
            set(
                orderIndex = index,
                exercise = (StrengthExercise.entries + listOf(null)).random(rs.random),
                repCount = rs.random.nextInt(0, 13),
                loadKg = if (measured && rs.random.nextInt(8) > 0) rs.random.nextInt(80, 481) / 4.0 else null,
                loadOrigin = origin,
                exerciseOrigin = FieldOrigin.entries.random(rs.random),
                repCountOrigin = FieldOrigin.entries.random(rs.random),
                startMicros = start,
                endMicros = cursor,
            )
        }
    }

    // Una sesión en la que todo cuenta y tiene su carga: ejercicio sabido, nada sin confirmar, y la carga apuntada o
    // la del peso corporal, que en estas propiedades siempre se da.
    val settledSessions = arbitrary { rs ->
        List(rs.random.nextInt(1, 8)) { index ->
            val onBodyWeight = rs.random.nextInt(4) == 0
            set(
                orderIndex = index,
                exercise = StrengthExercise.entries.random(rs.random),
                repCount = rs.random.nextInt(0, 13),
                loadKg = if (onBodyWeight) null else rs.random.nextInt(80, 481) / 4.0,
                loadOrigin = if (onBodyWeight) LoadOrigin.BODY_WEIGHT else written.random(rs.random),
                exerciseOrigin = settled.random(rs.random),
                repCountOrigin = settled.random(rs.random),
            )
        }
    }
    val bodyWeights = Arb.int(160..480).map { it / 4.0 }.orNull()
    val targets = Arb.element(StrengthExercise.entries + listOf(null))
    val registries = Arb.enum<StrengthRegistryState>()

    // La carga de una serie, contada aparte: el peso corporal en las dominadas, ninguna sin medir, y si no, la
    // apuntada.
    fun loadOf(
        set: StrengthSetRecord,
        bodyWeight: Double?,
    ): Double? = when (set.loadOrigin) {
        LoadOrigin.BODY_WEIGHT -> bodyWeight
        LoadOrigin.UNMEASURED -> null
        else -> set.loadKg
    }

    // Si una serie entra en el tonelaje de [target], contado aparte: no es una que no lo era, y es de ese ejercicio o
    // de uno que no se sabe.
    fun entersFor(
        set: StrengthSetRecord,
        target: StrengthExercise?,
    ): Boolean {
        val notASet = set.exercise == null && set.exerciseOrigin == FieldOrigin.CORRECTED
        val unknown = set.exercise == null || set.exerciseOrigin == FieldOrigin.UNCONFIRMED
        return !notASet && (target == null || set.exercise == target || unknown)
    }

    "en una sesión definitiva sale exacto: incompleto con cuántas faltan, ninguno, o la suma" {
        checkAll(sessions, targets, bodyWeights) { sets, target, bodyWeight ->
            val candidates = sets.filter { entersFor(it, target) }
            val missing = candidates.count { !StrengthTotals.counts(it) || loadOf(it, bodyWeight) == null }
            val expected = when {
                missing > 0 -> Tonnage.Incomplete(missingSets = missing)
                candidates.isEmpty() -> Tonnage.NoSets
                else -> Tonnage.Complete(kg = candidates.sumOf { checkNotNull(loadOf(it, bodyWeight)) * it.repCount })
            }
            StrengthTotals.tonnage(definitive, sets, target, bodyWeight) shouldBe expected
        }
    }

    "nunca da un número con una serie que entra y no cuenta o no tiene carga, ni con la sesión provisional" {
        checkAll(registries, sessions, targets, bodyWeights) { registry, sets, target, bodyWeight ->
            val tonnage = StrengthTotals.tonnage(session(registryState = registry), sets, target, bodyWeight)
            if (tonnage is Tonnage.Complete) {
                registry shouldBe StrengthRegistryState.DEFINITIVE
                sets.filter { entersFor(it, target) }.forEach { set ->
                    withClue(set) {
                        StrengthTotals.counts(set).shouldBeTrue()
                        loadOf(set, bodyWeight).shouldNotBeNull()
                    }
                }
            }
        }
    }

    "una sesión provisional nunca da un número: incompleta con series, sin analizar sin ellas" {
        checkAll(sessions, targets, bodyWeights) { sets, target, bodyWeight ->
            val tonnage = StrengthTotals.tonnage(provisional, sets, target, bodyWeight)
            val real = sets.filterNot { it.exercise == null && it.exerciseOrigin == FieldOrigin.CORRECTED }
            if (real.isEmpty()) {
                tonnage shouldBe Tonnage.NotAnalyzed
            } else {
                tonnage.shouldBeInstanceOf<Tonnage.Incomplete>()
            }
        }
    }

    "con todo contado y con carga da la suma, y la misma sesión provisional, incompleta sin que falte ninguna" {
        checkAll(settledSessions, targets) { sets, target ->
            val candidates = sets.filter { target == null || it.exercise == target }
            val sum = candidates.sumOf { checkNotNull(loadOf(it, bodyWeightKg)) * it.repCount }
            val expected = if (candidates.isEmpty()) Tonnage.NoSets else Tonnage.Complete(kg = sum)
            StrengthTotals.tonnage(definitive, sets, target, bodyWeightKg) shouldBe expected
            StrengthTotals.tonnage(provisional, sets, target, bodyWeightKg) shouldBe Tonnage.Incomplete(missingSets = 0)
        }
    }

    "una serie sin medir, sin confirmar o sin clasificar que podía contar deja incompleto lo que estaba completo" {
        checkAll(settledSessions, targets) { sets, target ->
            val exercise = target ?: StrengthExercise.SQUAT
            val next = sets.size
            val spoilers = listOf(
                set(next, exercise = exercise, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED),
                set(next, exercise = exercise, repCountOrigin = FieldOrigin.UNCONFIRMED),
                set(next, exercise = exercise, exerciseOrigin = FieldOrigin.UNCONFIRMED),
                set(next, exercise = null),
            )
            for (spoiler in spoilers) {
                withClue(spoiler) {
                    StrengthTotals.tonnage(definitive, sets + spoiler, target, bodyWeightKg) shouldBe
                        Tonnage.Incomplete(missingSets = 1)
                }
            }
        }
    }

    "una serie que no lo era, o una de otra sesión, no mueve el tonelaje" {
        checkAll(registries, sessions, targets, bodyWeights) { registry, sets, target, bodyWeight ->
            val owner = session(registryState = registry)
            val notASet = set(sets.size, exercise = null, exerciseOrigin = FieldOrigin.CORRECTED, loadKg = null)
            val elsewhere = set(0, loadKg = null, loadOrigin = LoadOrigin.UNMEASURED, sessionId = "otra")
            StrengthTotals.tonnage(owner, sets + notASet + elsewhere, target, bodyWeight) shouldBe
                StrengthTotals.tonnage(owner, sets, target, bodyWeight)
        }
    }

    "una serie que no cuenta, o que no levantó nada, no mueve la mejor serie, por mucha carga que lleve" {
        checkAll(sessions, bodyWeights) { sets, bodyWeight ->
            val unclassified = set(sets.size, exercise = null, loadKg = 500.0)
            val unconfirmed = set(sets.size + 1, loadKg = 500.0, exerciseOrigin = FieldOrigin.UNCONFIRMED)
            val lifeless = set(sets.size + 2, loadKg = 500.0, repCount = 0, repCountOrigin = FieldOrigin.CONFIRMED)
            StrengthTotals.bestSet(sets + unclassified + unconfirmed + lifeless) { bodyWeight } shouldBe
                StrengthTotals.bestSet(sets) { bodyWeight }
        }
    }

    "la mejor serie cuenta, tiene su carga y alguna rep, y ninguna la supera: ni en carga, ni con la misma en reps" {
        checkAll(sessions, bodyWeights) { sets, bodyWeight ->
            val best = StrengthTotals.bestSet(sets) { bodyWeight }
            // una de 0 reps no levantó nada: no compite, aunque cuente
            val rivals = sets.filter { StrengthTotals.counts(it) && it.repCount > 0 && loadOf(it, bodyWeight) != null }
            if (rivals.isEmpty()) {
                best.shouldBeNull()
            } else {
                val chosen = best.shouldNotBeNull()
                val top = rivals.maxOf { checkNotNull(loadOf(it, bodyWeight)) }
                loadOf(chosen, bodyWeight) shouldBe top
                val sameLoad = rivals.filter { loadOf(it, bodyWeight) == top }
                chosen.repCount shouldBe sameLoad.maxOf { it.repCount }
                chosen.orderIndex shouldBe sameLoad.filter { it.repCount == chosen.repCount }.minOf { it.orderIndex }
            }
        }
    }

    "el descanso medio, si lo hay, cae entre el menor y el mayor de los descansos entre adyacentes que cuentan" {
        checkAll(sessions, targets) { sets, target ->
            val rests = sets
                .filterNot { it.exercise == null && it.exerciseOrigin == FieldOrigin.CORRECTED }
                .zipWithNext()
                .filter { (a, b) -> StrengthTotals.counts(a) && StrengthTotals.counts(b) && a.exercise == b.exercise }
                .filter { (a, _) -> target == null || a.exercise == target }
                .map { (a, b) -> b.startMicros - a.endMicros }
            val mean = StrengthTotals.meanRestMicros(sets, target)
            if (rests.isEmpty()) {
                mean.shouldBeNull()
            } else {
                val value = mean.shouldNotBeNull()
                value shouldBeGreaterThanOrEqual rests.min()
                value shouldBeLessThanOrEqual rests.max()
            }
        }
    }

    "las completas no pasan de las reps, y sin todas las marcas o con más o menos reps que la serie, no se dicen" {
        val marks = listOf(true, false, null)
        val cases = arbitrary { rs ->
            val reps = List(rs.random.nextInt(0, 12)) { repRecord(marks.random(rs.random), marks.random(rs.random)) }
            val declared = if (rs.random.nextBoolean()) reps.size else rs.random.nextInt(0, 13)
            set(0, repCount = declared) to reps
        }
        checkAll(cases) { (series, reps) ->
            val full = StrengthTotals.fullRangeCount(series, reps)
            val measured = reps.all { it.bottomReached != null && it.topReached != null }
            if (measured && reps.size == series.repCount) {
                full.shouldNotBeNull() shouldBeInRange 0..reps.size
            } else {
                full.shouldBeNull()
            }
        }
    }
})
