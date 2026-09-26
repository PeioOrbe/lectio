package app.lectio.feature.stats

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.domain.BucketOption
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.ComprehensionChartRequest
import app.lectio.domain.ReadingCards
import app.lectio.domain.RetentionCard
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * **P1 por los dos lados, en el estado del panel** (docs/00; G315).
 *
 * El panel tiene tres cosas que no se pueden confundir y que un booleano o un nulo escribirían igual: una
 * sección **sin leer**, una sección **que falló** y una sección **leída y vacía**. Solo la tercera permite
 * afirmar algo —«aquí no hay nada medido»—; con las otras dos no se sabe, y decir que no hay nada que medir
 * es tan falso como esconder que sí lo hay, con el agravante de que suena prudente.
 *
 * Estos tests fijan eso y el selector: que la pantalla pueda pedir lo que docs/07 §8.1 dice que hay que
 * poder pedir —otro bucket, la curva de hace N observaciones— y que cambiar de pestaña no toque lo que se
 * le pide al gráfico.
 */
class StatsDashboardStateTest : StringSpec({

    val bucket = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)
    val other = AdaptiveBucket("local", ModeFamily.FREE_PAGE, GenreFamily.NARRATIVE)
    val option = BucketOption(bucket = bucket, observations = 12, points = 14)

    "una sección sin leer no dice que no haya nada que dibujar" {
        withClue("mientras el gráfico carga no se sabe: afirmar que no hay nada es el error simétrico de G315") {
            DashboardUiState().hasNothingYet shouldBe false
        }
        DashboardUiState(chart = DashboardSection.Failed).hasNothingYet shouldBe false
    }

    "solo una sección leída y vacía permite decir que todavía no hay nada que dibujar" {
        val empty = DashboardUiState(chart = DashboardSection.Ready(ComprehensionChart()))
        empty.hasNothingYet shouldBe true

        val withOne = DashboardUiState(
            chart = DashboardSection.Ready(ComprehensionChart(options = listOf(option), selected = bucket)),
        )
        withOne.hasNothingYet shouldBe false
    }

    /**
     * El selector ofrece un grupo en cuanto hay **una** lectura suya, medida o no: importar un texto, leer un
     * trozo y salir sin responder el cuestionario deja un grupo con cero puntos y cero observaciones. Con la
     * lista de opciones vacía como condición, esa lectura apagaba la tarjeta que explica por dónde se empieza
     * y dejaba el panel vacío y mudo, que es lo contrario de lo que la tarjeta hace.
     */
    "un grupo sin nada dibujable ni ninguna observación no enciende el panel" {
        val nothing = option.copy(observations = 0, points = 0)
        fun stateWith(vararg options: BucketOption) = DashboardUiState(
            chart = DashboardSection.Ready(ComprehensionChart(options = options.toList(), selected = bucket)),
        )
        withClue("una lectura sin comprensión medida no dibuja punto ni deja observación: sigue sin haber nada") {
            stateWith(nothing).hasNothingYet shouldBe true
        }
        withClue("un solo punto dibujable ya es algo que enseñar") {
            stateWith(nothing.copy(points = 1)).hasNothingYet shouldBe false
        }
        withClue("y una observación también, aunque su lectura no se pueda dibujar") {
            stateWith(nothing.copy(observations = 1)).hasNothingYet shouldBe false
        }
    }

    "el panel dice que se está leyendo mientras le falte una sola sección" {
        DashboardUiState().loading shouldBe true
        val readAll = DashboardUiState(
            chart = DashboardSection.Ready(ComprehensionChart()),
            sustainable = DashboardSection.Ready(null),
            heatMap = DashboardSection.Ready(emptyList()),
            cards = DashboardSection.Ready(ReadingCards()),
            drills = DashboardSection.Ready(emptyList()),
            retention = DashboardSection.Ready(RetentionCard()),
        )
        readAll.loading shouldBe false
        withClue("una sola sin leer basta: el resto está, pero el panel no está entero") {
            readAll.copy(retention = DashboardSection.Loading).loading shouldBe true
        }
        withClue("una que falló tampoco es «cargando»: se dice distinto, y en su hueco") {
            readAll.copy(retention = DashboardSection.Failed).loading shouldBe false
        }
    }

    "derivar de una sección no pierde que no se ha leído" {
        val ready: DashboardSection<ComprehensionChart> =
            DashboardSection.Ready(ComprehensionChart(options = listOf(option), selected = bucket))
        ready.map { it.selected } shouldBe DashboardSection.Ready(bucket)
        val loading: DashboardSection<ComprehensionChart> = DashboardSection.Loading
        val failed: DashboardSection<ComprehensionChart> = DashboardSection.Failed
        withClue("el bucket de un gráfico sin leer no es «no hay bucket»: sigue sin saberse") {
            loading.map { it.selected } shouldBe DashboardSection.Loading
            failed.map { it.selected } shouldBe DashboardSection.Failed
        }
    }

    "el selector pide bucket y curva superpuesta, y la pestaña no pide nada" {
        val empty = ComprehensionChartRequest()
        empty.after(StatsIntent.SelectBucket(bucket)) shouldBe ComprehensionChartRequest(bucket = bucket)

        val asked = empty
            .after(StatsIntent.SelectBucket(bucket))
            .after(StatsIntent.ShowPreviousCurve(PREVIOUS))
        asked shouldBe ComprehensionChartRequest(bucket = bucket, previousObservations = PREVIOUS)

        withClue("cambiar de bucket no quita la superposición: es del bucket que se mire, no de uno fijo") {
            asked.after(StatsIntent.SelectBucket(other)) shouldBe
                ComprehensionChartRequest(bucket = other, previousObservations = PREVIOUS)
        }
        withClue("y se puede quitar, que es lo que null significa") {
            asked.after(StatsIntent.ShowPreviousCurve(null)) shouldBe ComprehensionChartRequest(bucket = bucket)
        }
        withClue("la pestaña es de la pantalla y no del gráfico: no vuelve a ajustar ninguna curva") {
            asked.after(StatsIntent.SelectTab(StatsTab.SESSIONS)) shouldBe asked
        }
    }
})

/** «La curva de hace 20 sesiones» de docs/07 §8.1, contada en observaciones. */
private const val PREVIOUS = 20
