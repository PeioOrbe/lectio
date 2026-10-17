package app.lectio.engine.strength

import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.config
import app.lectio.engine.strength.StrengthFixtures.reading
import app.lectio.engine.strength.StrengthFixtures.rep
import app.lectio.engine.strength.StrengthFixtures.set
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary

/**
 * Una serie por juzgar con todo lo que la juzga: sus reps, las series de antes en la sesión, las lecturas de la sesión
 * y el congelado. La serie es la siguiente a las de antes, `"s1-<orderIndex>"` de la sesión `"s1"`.
 */
internal data class JudgeCase(
    val reps: List<RepObservation>,
    val previousSets: List<StrengthSetRecord>,
    val readings: List<LoadReading>,
    val config: StrengthConfigSnapshot,
) {
    val orderIndex: Int get() = previousSets.size

    fun judge(): SetJudgement = SetJudge.judge("s1-$orderIndex", "s1", orderIndex, reps, previousSets, readings, config)
}

/** Lo que comparten los tests de las reglas de una serie, [SetJudge] y [AnswerRules]. */
internal object StrengthArbs {
    /**
     * Una serie cualquiera: de una a doce reps en orden de inicio desde el minuto; hasta dos series antes, alguna que
     * no lo era; hasta cuatro lecturas en el minuto y medio de vídeo, dentro y fuera de su ventana, con los discos del
     * inventario, con alguno ajeno, desordenados, de un lado ilegible, distintos a cada lado, sin la tarjeta o con
     * poca confianza; y umbrales cualquiera.
     *
     * Cada parte es segura o cualquiera, a partes iguales: el ejercicio, el mismo en todas las reps y en el umbral o
     * por encima, o de cualquiera o de ninguno con cualquier confianza; las reps, todas en el umbral o por encima, o
     * con cualquier confianza; y la carga, con una lectura buena en su ventana o sin ella. Así salen series sin
     * ninguna duda, con cada una y con todas.
     *
     * Confianzas y umbrales en múltiplos de 1/1024, como en los veredictos: así las sumas son exactas. Los umbrales,
     * de 0,5 a 0,989, dentro de lo que deja `StrengthPreferences.coherent()`, que así no los toca.
     */
    val judgeCases: Arb<JudgeCase> = arbitrary { rs ->
        val exerciseThreshold = rs.random.nextInt(512, 1014)
        val repThreshold = rs.random.nextInt(512, 1014)
        val loadThreshold = rs.random.nextInt(512, 1014)
        fun confidence(atLeast: Int = 0) = rs.random.nextInt(atLeast, 1025) / 1024.0
        val sureExercise = StrengthExercise.entries.random(rs.random).takeIf { rs.random.nextBoolean() }
        val sureReps = rs.random.nextBoolean()
        var cursor = 60 * SECOND + rs.random.nextLong(0, 30) * SECOND
        val reps = List(rs.random.nextInt(1, 13)) {
            val observed = rep(
                startMicros = cursor,
                exercise = sureExercise ?: EXERCISES.random(rs.random),
                exerciseConfidence = confidence(atLeast = if (sureExercise != null) exerciseThreshold else 0),
                confidence = confidence(atLeast = if (sureReps) repThreshold else 0),
            )
            cursor += rs.random.nextLong(0, 4 * SECOND)
            observed
        }
        val previousSets = List(rs.random.nextInt(0, 3)) { index ->
            val notASet = rs.random.nextInt(4) == 0
            set(
                orderIndex = index,
                exercise = if (notASet) null else StrengthExercise.SQUAT,
                exerciseOrigin = if (notASet) FieldOrigin.CORRECTED else FieldOrigin.DETECTED,
                startMicros = index * 20 * SECOND,
                endMicros = index * 20 * SECOND + 10 * SECOND,
            )
        }
        val anyReadings = List(rs.random.nextInt(0, 5)) {
            val side = SIDES.random(rs.random)
            reading(
                left = side,
                right = if (rs.random.nextInt(4) == 0) SIDES.random(rs.random) else side,
                confidence = confidence(),
                cardVisible = rs.random.nextInt(5) > 0,
                atMicros = rs.random.nextLong(0, 90) * SECOND,
            )
        }
        // una buena, en la ventana de la serie: del final de la última de antes que lo era a su primera rep
        val windowStart = previousSets.lastOrNull { !StrengthTotals.isNotASet(it) }?.endMicros ?: 0
        val good = reading(
            left = GOOD_SIDES.random(rs.random),
            confidence = confidence(atLeast = loadThreshold),
            atMicros = rs.random.nextLong(windowStart, reps.first().startMicros + 1),
        ).takeIf { rs.random.nextBoolean() }
        JudgeCase(
            reps = reps,
            previousSets = previousSets,
            readings = (listOfNotNull(good) + anyReadings).shuffled(rs.random),
            config = config(
                exerciseThreshold = exerciseThreshold / 1024.0,
                repThreshold = repThreshold / 1024.0,
                loadThreshold = loadThreshold / 1024.0,
            ),
        )
    }

    private val EXERCISES: List<StrengthExercise?> = StrengthExercise.entries + listOf(null)

    /** Lados leídos: ilegible, la barra sola, cargas del inventario, un peso ajeno y uno desordenado. */
    private val SIDES: List<List<Double>?> = listOf(
        null,
        emptyList(),
        listOf(20.0),
        listOf(20.0, 10.0),
        listOf(15.0, 5.0),
        listOf(25.0),
        listOf(10.0, 20.0),
    )

    /** Lados que el inventario de fábrica puede cargar: de la barra sola a los cuatro discos. */
    private val GOOD_SIDES: List<List<Double>> = listOf(
        emptyList(),
        listOf(20.0),
        listOf(20.0, 10.0),
        listOf(20.0, 15.0, 10.0, 5.0),
    )
}
