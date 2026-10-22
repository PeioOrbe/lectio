package app.lectio.engine.strength

import app.lectio.core.model.StrengthExercise
import app.lectio.engine.strength.StrengthFixtures.rep
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeBetween
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll

/**
 * El ejercicio de una serie por voto ponderado de sus reps (encargo §3): dudoso sin ejercicio, con empate o con la
 * confianza por debajo del umbral, y la confianza, el apoyo del elegido entre todas las reps.
 *
 * Las confianzas y los umbrales son múltiplos de 1/1024: así las sumas son exactas y la frontera —confianza igual al
 * umbral— se prueba tal cual, sin que el redondeo de una suma la mueva un ulp.
 */
class ExerciseVerdictsProperties : StringSpec({
    val thresholds = Arb.int(512..1014).map { it / 1024.0 }
    val votes = arbitrary { rs ->
        rep(
            startMicros = 0,
            exercise = (StrengthExercise.entries + listOf(null)).random(rs.random),
            exerciseConfidence = rs.random.nextInt(0, 1025) / 1024.0,
        )
    }
    val series = Arb.list(votes, 1..12)

    // El apoyo de cada ejercicio, contado aparte: la suma de las confianzas de sus reps, en el orden de la serie.
    fun scoresOf(reps: List<RepObservation>): Map<StrengthExercise, Double> = reps
        .mapNotNull { rep -> rep.exercise?.let { it to rep.exerciseConfidence } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, confidences) -> confidences.sum() }

    "la confianza va de 0 a 1, y el elegido es el único con más apoyo" {
        checkAll(series, thresholds) { reps, threshold ->
            val verdict = ExerciseVerdicts.of(reps, threshold)
            verdict.confidence.shouldBeBetween(0.0, 1.0, 0.0)
            val scores = scoresOf(reps)
            val elected = verdict.exercise
            if (elected != null) {
                val best = scores.getValue(elected)
                scores.values.count { it >= best } shouldBe 1
                verdict.confidence shouldBe best / reps.size
            }
        }
    }

    "es dudosa justo cuando no hay ejercicio, hay empate arriba o la confianza no llega al umbral" {
        checkAll(series, thresholds) { reps, threshold ->
            val verdict = ExerciseVerdicts.of(reps, threshold)
            val best = scoresOf(reps).values.maxOrNull()
            val tie = scoresOf(reps).values.count { it == best } > 1
            (verdict.exercise == null) shouldBe (best == null || tie)
            verdict.doubtful shouldBe (best == null || tie || best / reps.size < threshold)
        }
    }

    "todas del mismo ejercicio y en el umbral o por encima: no se pregunta, y la confianza es la media" {
        val sameExercise = arbitrary { rs ->
            val exercise = StrengthExercise.entries.random(rs.random)
            val floor = rs.random.nextInt(512, 1015)
            val confidences = List(rs.random.nextInt(1, 13)) { rs.random.nextInt(floor, 1025) / 1024.0 }
            Triple(exercise, floor / 1024.0, confidences.map { rep(0, exercise = exercise, exerciseConfidence = it) })
        }
        checkAll(sameExercise) { (exercise, threshold, reps) ->
            ExerciseVerdicts.of(reps, threshold) shouldBe ExerciseVerdict(
                exercise = exercise,
                confidence = reps.map { it.exerciseConfidence }.average(),
                doubtful = false,
            )
        }
    }

    "una rep sin ejercicio no apoya a ninguno: rebaja la confianza y no cambia el elegido" {
        checkAll(series, thresholds) { reps, threshold ->
            val before = ExerciseVerdicts.of(reps, threshold)
            val after = ExerciseVerdicts.of(reps + rep(0, exercise = null, exerciseConfidence = 1.0), threshold)
            after.exercise shouldBe before.exercise
            after.confidence shouldBeLessThanOrEqual before.confidence
        }
    }

    "ninguna rep con ejercicio: ninguno, confianza 0 y se pregunta" {
        val reps = List(4) { rep(it * StrengthFixtures.SECOND, exercise = null, exerciseConfidence = 0.0) }
        ExerciseVerdicts.of(reps, 0.8) shouldBe ExerciseVerdict(exercise = null, confidence = 0.0, doubtful = true)
    }

    "con empate arriba no se elige ninguno, aunque la confianza pase el umbral" {
        val reps = listOf(
            rep(0, exercise = StrengthExercise.SQUAT, exerciseConfidence = 1.0),
            rep(0, exercise = StrengthExercise.BENCH_PRESS, exerciseConfidence = 1.0),
        )
        ExerciseVerdicts.of(reps, 0.5) shouldBe ExerciseVerdict(exercise = null, confidence = 0.5, doubtful = true)
    }

    "el voto pondera: una sentadilla segura gana a dos bancas dudosas, pero con poca confianza se pregunta" {
        val reps = listOf(
            rep(0, exercise = StrengthExercise.BENCH_PRESS, exerciseConfidence = 0.25),
            rep(0, exercise = StrengthExercise.SQUAT, exerciseConfidence = 0.75),
            rep(0, exercise = StrengthExercise.BENCH_PRESS, exerciseConfidence = 0.25),
        )
        ExerciseVerdicts.of(reps, 0.8) shouldBe
            ExerciseVerdict(exercise = StrengthExercise.SQUAT, confidence = 0.25, doubtful = true)
        ExerciseVerdicts.of(reps, 0.0) shouldBe
            ExerciseVerdict(exercise = StrengthExercise.SQUAT, confidence = 0.25, doubtful = false)
    }

    "justo en el umbral no se pregunta" {
        val reps = List(2) { rep(0, exercise = StrengthExercise.PULL_UP, exerciseConfidence = 0.75) }
        ExerciseVerdicts.of(reps, 0.75) shouldBe
            ExerciseVerdict(exercise = StrengthExercise.PULL_UP, confidence = 0.75, doubtful = false)
    }

    "una serie sin reps, o un umbral fuera de 0..1, se rechazan" {
        shouldThrow<IllegalArgumentException> { ExerciseVerdicts.of(emptyList(), 0.8) }
        shouldThrow<IllegalArgumentException> { ExerciseVerdicts.of(listOf(rep(0)), 1.5) }
        shouldThrow<IllegalArgumentException> { ExerciseVerdicts.of(listOf(rep(0)), Double.NaN) }
    }
})
