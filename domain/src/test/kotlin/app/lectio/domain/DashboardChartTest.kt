package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.engine.metrics.corrected
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * El gráfico principal con selector de bucket (docs/07 §8.1, G308).
 *
 * Lo que estos casos protegen: que la curva se **reajuste** desde las observaciones guardadas y no se lea
 * de ningún `w50` —que `adaptive_update` no guarda—; que un bucket flaco no se disimule; que la nube y las
 * observaciones se cuenten por separado; y que la línea de objetivo vaya donde manda la conversión a
 * comprensión corregida y no en el 85 % del eje.
 */
class DashboardChartTest : StringSpec({

    "abre el bucket con más observaciones, y el criterio es determinista" {
        runTest {
            val world = ChartWorld()
            val flaco = DashboardFixtures.bucket(genre = GenreFamily.NARRATIVE)
            val gordo = DashboardFixtures.bucket(genre = GenreFamily.INFORMATIVE)
            world.state(flaco, observations = 3)
            world.state(gordo, observations = 12)

            world.chart().selected shouldBe gordo
        }
    }

    "un bucket con lecturas y sin estado sale en el selector con cero observaciones" {
        // Una lectura de antes de que existiera el adaptativo se dibuja y no dejó fila en `adaptive_update`:
        // si el selector solo mirara los estados, su bucket no se podría elegir.
        runTest {
            val world = ChartWorld()
            world.reading("a", atMillis = 1_000)

            val option = world.chart().options.single { it.bucket == DashboardFixtures.bucket() }
            option.observations shouldBe 0
            option.points shouldBe 1
        }
    }

    "con menos de ocho observaciones no hay curva: se enseñan los puntos y se dice cuántas faltan" {
        runTest {
            val world = ChartWorld()
            val bucket = DashboardFixtures.bucket()
            world.reading("a", atMillis = 1_000)
            world.observations(bucket, n = 7)

            val chart = world.chart(bucket)
            val flaco = chart.curve.shouldBeInstanceOf<BucketCurve.NotEnoughObservations>()
            flaco.observations shouldBe 7
            flaco.needed shouldBe 8
            chart.cloud.map { it.context.sessionId } shouldBe listOf("a")
        }
    }

    "con ocho observaciones la curva se ajusta y da su sostenible con su ±" {
        runTest {
            val world = ChartWorld()
            val bucket = DashboardFixtures.bucket()
            world.observations(bucket, n = 8)

            val fitted = world.chart(bucket).curve.shouldBeInstanceOf<BucketCurve.Fitted>()
            fitted.observations shouldBe 8
            val sustainable = fitted.sustainable.shouldBeInstanceOf<SustainableSpeed.At>()
            (sustainable.wpm > 0.0) shouldBe true
            sustainable.hasErrorBand shouldBe true
            (sustainable.errorWpm > 0.0) shouldBe true
            // lleva su comprensión en la definición: es la abscisa donde la curva cruza el objetivo
            sustainable.target.raw shouldBe UserPreferences().comprehensionTarget
        }
    }

    "la curva de hace N observaciones se reajusta con otras observaciones y da otra cosa" {
        // Es la trampa de docs/08 §8: `adaptive_update` guarda `sustainableWpm` y no `w50`/`slope`, así que
        // la curva de entonces hay que volver a ajustarla. Leyendo el campo, las dos curvas de este caso
        // saldrían iguales: los dieciséis ajustes guardan el mismo `sustainableWpm`.
        runTest {
            val world = ChartWorld()
            val bucket = DashboardFixtures.bucket()
            world.observations(bucket, n = 8, from = 300.0)
            world.observations(bucket, n = 8, from = 600.0, idOffset = 8)

            val chart = world.chart(bucket, previousObservations = 8)
            val now = chart.curve.shouldBeInstanceOf<BucketCurve.Fitted>()
            val before = chart.previous.shouldNotBeNull().shouldBeInstanceOf<BucketCurve.Fitted>()

            now.fit.w50 shouldNotBe before.fit.w50
            // la de antes se ajustó sin las ocho últimas: ocho observaciones exactas, no dieciséis
            before.observations shouldBe 8
            now.observations shouldBe 16
        }
    }

    "el objetivo se enseña en bruta y se convierte a corregida con la k de la lectura" {
        // docs/07 §8.1: el eje es comprensión corregida y el objetivo se configura en bruta; con k = 4, el
        // 85 % bruto es el 80 % corregido, y la línea va donde manda la conversión.
        runTest {
            val world = ChartWorld()
            world.reading("a", atMillis = 1_000, optionCount = 4)

            val target = world.chart().target.shouldNotBeNull()
            target.raw shouldBe UserPreferences().comprehensionTarget
            target.corrected shouldBe (corrected(UserPreferences().comprehensionTarget, 4) plusOrMinus 1e-12)
            target.optionCount shouldBe 4
            target.mixedOptionCounts shouldBe false
        }
    }

    "si las lecturas del bucket mezclan k, la tarjeta lo dice en vez de promediarlas" {
        runTest {
            val world = ChartWorld()
            world.reading("a", atMillis = 1_000, optionCount = 4)
            world.reading("b", atMillis = 2_000, optionCount = 3)

            val target = world.chart().target.shouldNotBeNull()
            target.mixedOptionCounts shouldBe true
            // la k de la más reciente, que es la que manda para convertir el objetivo (docs/04 §6.2)
            target.optionCount shouldBe 3
        }
    }

    "lo que no se dibuja se cuenta con su motivo" {
        runTest {
            val world = ChartWorld()
            world.reading("a", atMillis = 1_000)
            world.reading("b", atMillis = 2_000, comprehension = null)
            world.reading("c", atMillis = 3_000, excluded = true)

            val chart = world.chart()
            chart.cloud.map { it.context.sessionId } shouldBe listOf("a")
            chart.leftOut.notMeasured shouldBe 1
            chart.leftOut.excludedFromAnalysis shouldBe 1
        }
    }

    "una lectura medida sin WPM en el eje no se dibuja y se dice" {
        // Una página libre sin tiempo activo: su WPM real es 0, y un punto en x = 0 diría que leyó a cero.
        runTest {
            val world = ChartWorld()
            world.reading("a", atMillis = 1_000, mode = ReadingMode.CONVENTIONAL, nominalWpm = 0)

            val chart = world.chart(DashboardFixtures.bucket(mode = ModeFamily.FREE_PAGE))
            chart.cloud.shouldBeEmpty()
            chart.leftOut.noSpeedAxis shouldBe 1
        }
    }

    "recién instalada no hay gráfico y no se inventa ningún bucket" {
        runTest { ChartWorld().chart() shouldBe ComprehensionChart() }
    }
})

/** El mundo del gráfico: las sesiones con su espejo, y los estados y ajustes en el doble del adaptativo. */
private class ChartWorld {
    private val dashboard = FakeDashboardRepository()
    private val profiles = FakeProfileRepository()
    private val adaptive = FakeAdaptiveRepository(profiles)
    private val sessions = FakeSessionRepository(adaptive, profiles)
    private val settings = FakeSettingsRepository()
    private val observe = ObserveComprehensionChart(dashboard, sessions, adaptive, settings)
    private val steps = mutableListOf<SessionStepRecord>()

    suspend fun chart(
        bucket: AdaptiveBucket? = null,
        previousObservations: Int? = null,
    ): ComprehensionChart {
        dashboard.setSteps(steps.toList())
        return observe(ComprehensionChartRequest(bucket, previousObservations)).first()
    }

    /** Una lectura de un texto ya cerrada, con su paso 0 espejo. */
    @Suppress("LongParameterList") // los hechos de la lectura que el gráfico mira, cada uno con su nombre
    suspend fun reading(
        id: String,
        atMillis: Long,
        mode: ReadingMode = ReadingMode.RSVP,
        genre: TextGenre = TextGenre.DIVULGACION,
        comprehension: Double? = 0.80,
        optionCount: Int = 4,
        excluded: Boolean = false,
        nominalWpm: Int = 400,
    ) {
        val session = DashboardFixtures.freeSession(
            id = id,
            atMillis = atMillis,
            mode = mode,
            genre = genre,
            nominalWpm = nominalWpm,
            achievedWpm = nominalWpm.toDouble(),
            comprehension = comprehension,
            optionCount = optionCount,
            excluded = excluded,
        )
        sessions.create(session)
        steps += SessionStepRecord.mirrorOf(session)
    }

    suspend fun state(
        bucket: AdaptiveBucket,
        observations: Int,
    ) {
        adaptive.upsert(stateOf(bucket, observations))
    }

    /**
     * [n] observaciones que describen una curva decreciente a partir de [from]: cada una 25 WPM más rápida y
     * un poco peor, lo justo para que el ajuste tenga algo que ajustar. Los instantes crecen con el índice,
     * que es de lo que depende cuáles se salta la curva anterior.
     */
    suspend fun observations(
        bucket: AdaptiveBucket,
        n: Int,
        from: Double = 350.0,
        idOffset: Int = 0,
    ) {
        repeat(n) { i ->
            val index = idOffset + i
            adaptive.recordUpdate(
                DashboardFixtures.update(
                    id = "u$index",
                    bucket = bucket,
                    atMillis = FIRST_UPDATE_MILLIS + index,
                    wpm = from + i * WPM_STEP,
                    comprehensionRaw = (TOP_COMPREHENSION - i * COMPREHENSION_STEP).coerceIn(0.3, 1.0),
                ),
            )
        }
    }

    private fun stateOf(
        bucket: AdaptiveBucket,
        observations: Int,
    ) = AdaptiveStateRecord(
        bucket = bucket,
        priorAsymptote = 0.92,
        priorW50 = 450.0,
        priorSlope = 90.0,
        w50 = 450.0,
        slope = 90.0,
        asymptote = 0.92,
        fitConfidence = observations.toDouble() / (observations + 8),
        observationCount = observations,
        currentTargetWpm = 400,
        sustainableWpm = 420,
        sustainableWpmError = 38,
        plateauDetected = false,
        plateauWpm = null,
        lastComprehension = 0.85,
        consecutiveHighComprehension = 0,
        consecutiveLowComprehension = 0,
        sessionsSinceProbe = 0,
        fatigueCap = null,
        updatedAt = Instant.EPOCH,
    )

    private companion object {
        const val WPM_STEP = 25.0
        const val TOP_COMPREHENSION = 0.95
        const val COMPREHENSION_STEP = 0.04
        const val FIRST_UPDATE_MILLIS = 1_000L
    }
}
