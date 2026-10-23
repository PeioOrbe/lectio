package app.lectio.feature.stats

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.domain.BacktrackCard
import app.lectio.domain.DashboardTrend
import app.lectio.domain.EmptyCellReason
import app.lectio.domain.FatiguePoint
import app.lectio.domain.FatigueVsSpeedCard
import app.lectio.domain.GenreHeatCell
import app.lectio.domain.LeftOutPasses
import app.lectio.domain.LeftOutReadings
import app.lectio.domain.ModeComparisonCard
import app.lectio.domain.ModeRow
import app.lectio.domain.RetentionCard
import app.lectio.domain.RetentionWindowSeries
import app.lectio.domain.SustainableBand
import app.lectio.domain.SustainableSeriesCard
import app.lectio.domain.TransferCard
import app.lectio.domain.TransferPoint
import app.lectio.domain.VolumeCard
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.metrics.RetentionGroup
import app.lectio.engine.metrics.ScoreFormula
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que las tarjetas del panel dicen **cuando no hay nada que dibujar**, que es donde P1 se juega algo
 * (docs/00, docs/07 §8.3). Las capturas enseñan cómo quedan; esto prueba lo que afirman.
 *
 * Cada prueba tiene la forma de la regla que vigila: que la frase que toca esté **y** que el 0 que sería
 * mentira no esté. La segunda mitad es la que se olvida, y es la que falla cuando alguien «rellena» una
 * celda vacía.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class CardStatesTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { LectioTheme(dynamicColor = false) { content() } }
        compose.waitForIdle()
    }

    /** Cuántos nodos dicen exactamente esto: 0 es «no aparece». */
    private fun nodes(text: String): Int = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    /** La frase [id] con [count] dentro, en la forma que toca a [count]. */
    private fun plural(
        @PluralsRes id: Int,
        count: Int,
    ): String = context.resources.getQuantityString(id, count, count)

    /**
     * Cuántas celdas del mapa lo llevan en su descripción. Va por la descripción y no por el texto porque
     * una celda **borra la semántica de su texto** y expone una sola descripción: si no, TalkBack diría cada
     * celda dos veces.
     */
    private fun cellsSaying(text: String): Int =
        compose.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().size

    /**
     * Las dieciséis celdas están, ninguna lleva número y cada una dice por qué. El «0 WPM» es la mentira
     * concreta que esta prueba persigue: un mapa de calor a cero se lee como «sostiene 0 WPM en jurídico».
     */
    @Test
    fun unaCeldaSinCurvaSeQuedaVaciaYLoDiceEnVezDeValerCero() {
        show { CardGenreHeatMap(cells = CardFixtures.heatMap(filled = 0) { EmptyCellReason.NO_DATA }) }

        cellsSaying(context.getString(R.string.stats_card_genre_cell_no_data)) shouldBe CELLS
        cellsSaying(context.getString(R.string.stats_card_genre_cell_wpm, 0)) shouldBe 0
        compose.onNodeWithText(
            context.getString(R.string.stats_card_genre_empty, CELLS, CELLS, CELLS, 0, 0),
        ).assertExists()
    }

    /**
     * Las dieciséis cifras del mapa son **velocidades sostenibles**, no WPM leídos, y el mapa lo dice tres
     * veces: en el título, en cada celda y con el mismo aviso 🟦 que lleva la serie de la sostenible. Un
     * mapa titulado «Por género» con «320 WPM» en la celda enseña dieciséis velocidades de lectura que nadie
     * ha medido (docs/00 P1, docs/07 §8.3).
     */
    @Test
    fun elMapaDiceQueSusCifrasSonVelocidadesSostenibles() {
        show { CardGenreHeatMap(cells = listOf(CardFixtures.filledCell(wpm = 320))) }

        compose.onNodeWithText(context.getString(R.string.stats_card_genre_title)).assertExists()
        cellsSaying(context.getString(R.string.stats_card_genre_cell_wpm, 320)) shouldBe 1
        compose.onNodeWithText(
            context.getString(R.string.stats_card_sustainable_definition),
            useUnmergedTree = true,
        ).assertExists()
    }

    /**
     * Una celda lleva su valor **una sola vez**: la caja pone la descripción y borra la semántica del texto
     * que contiene. Sin eso, TalkBack lee las dieciséis celdas dos veces cada una, treinta y dos paradas.
     */
    @Test
    fun unaCeldaDelMapaNoSeLeeDosVeces() {
        show { CardGenreHeatMap(cells = listOf(CardFixtures.filledCell(wpm = 435))) }

        val label = context.getString(R.string.stats_card_genre_cell_wpm, 435)
        nodes(label) shouldBe 0
        cellsSaying(label) shouldBe 1
    }

    /**
     * Los tres motivos de una celda vacía se escriben distinto: «no hay datos», «la curva no gobierna
     * todavía» y «ninguna velocidad alcanza el objetivo» no son lo mismo (`EmptyCellReason`).
     */
    @Test
    fun losTresMotivosDeUnaCeldaVaciaNoSeDicenIgual() {
        val reasons = EmptyCellReason.entries
        val cells = CardFixtures.heatMap(filled = 0) { reasons[it % reasons.size] }
        show { CardGenreHeatMap(cells = cells) }

        val labels = mapOf(
            EmptyCellReason.NO_DATA to R.string.stats_card_genre_cell_no_data,
            EmptyCellReason.NOT_ENOUGH_OBSERVATIONS to R.string.stats_card_genre_cell_few,
            EmptyCellReason.TARGET_UNREACHABLE to R.string.stats_card_genre_cell_unreachable,
        )
        // Los tres motivos tienen celdas y cada uno sale tantas veces como celdas suyas hay: si dos
        // compartieran texto, la suma de uno saldría de más y la del otro de menos.
        labels.forEach { (reason, label) ->
            val own = cells.count { it is GenreHeatCell.Empty && it.why == reason }
            own shouldBeGreaterThan 0
            cellsSaying(context.getString(label)) shouldBe own
        }
    }

    /** Una celda llena enseña su número **con su ± y sus dos recuentos**, que es su denominador. */
    @Test
    fun unaCeldaLlenaEnsenaSuDenominador() {
        val cell = CardFixtures.filledCell(wpm = 435, inBucket = 120)
        show { CardGenreHeatMap(cells = listOf(cell)) }

        compose.onNodeWithText(
            context.getString(
                R.string.stats_card_genre_cell_detail,
                context.getString(R.string.stats_family_word_by_word),
                context.getString(R.string.stats_genre_family_narrative),
                435,
                context.getString(R.string.stats_card_band, 20),
                40,
                120,
            ),
        ).assertExists()
    }

    /**
     * «Sin velocidad sostenible» no es «0 WPM sostenidos», y la tarjeta lo dice con una frase suya. El
     * objetivo no sale: sin serie no hay ninguna cifra a la que acompañe.
     */
    @Test
    fun laSostenibleSinNingunCierreNoEnsenaUnCero() {
        show { CardSustainableSeries(card = SustainableSeriesCard.NoData(CardFixtures.bucket())) }

        compose.onNodeWithText(context.getString(R.string.stats_card_sustainable_no_data)).assertExists()
        nodes(context.getString(R.string.stats_card_wpm, 0)) shouldBe 0
    }

    /**
     * La serie lleva su objetivo —en las dos escalas— y dice cuántos puntos no traen ±. Un ± que no se sabe
     * no se dibuja como una banda de ancho cero (`SustainableBand.Unknown`).
     */
    @Test
    fun laSerieLlevaSuObjetivoYDiceQueDosPuntosNoTraenBanda() {
        val card = SustainableSeriesCard.Series(
            bucket = CardFixtures.bucket(),
            points = listOf(
                CardFixtures.sustainablePoint(wpm = 380, minutes = 0, band = SustainableBand.Unknown),
                CardFixtures.sustainablePoint(wpm = 410, minutes = 60, band = SustainableBand.Unknown),
                CardFixtures.sustainablePoint(wpm = 435, minutes = 120),
            ),
            target = CardFixtures.target(),
            trend = DashboardTrend.of(listOf(380.0, 410.0, 435.0)),
        )
        show { CardSustainableSeries(card = card) }

        compose.onNodeWithText(plural(R.plurals.stats_card_band_unknown, 2)).assertExists()
        compose.onNodeWithText(
            context.getString(
                R.string.stats_card_target_value,
                context.getString(R.string.stats_card_percent, 85),
                context.getString(R.string.stats_card_percent, 80),
                4,
            ),
        ).assertExists()
        // Tres puntos no hacen una tendencia (docs/07 §8.3), y se dice cuántos hay.
        compose.onNodeWithText(context.getString(R.string.stats_card_no_trend, 5, 3)).assertExists()
    }

    /** Un solo punto sin ± se dice en singular: «1 puntos no traen ±» no es una frase. */
    @Test
    fun unSoloPuntoSinBandaSeDiceEnSingular() {
        val card = SustainableSeriesCard.Series(
            bucket = CardFixtures.bucket(),
            points = listOf(
                CardFixtures.sustainablePoint(wpm = 380, minutes = 0, band = SustainableBand.Unknown),
                CardFixtures.sustainablePoint(wpm = 410, minutes = 60),
            ),
            target = CardFixtures.target(),
            trend = DashboardTrend.of(listOf(380.0, 410.0)),
        )
        show { CardSustainableSeries(card = card) }

        val singular = plural(R.plurals.stats_card_band_unknown, 1)
        singular shouldStartWith "1 punto no trae ±"
        nodes(singular) shouldBe 1
    }

    /**
     * Sin ningún punto de la línea base, la tarjeta no explica un cuadro que no dibuja: «0 puntos son de la línea
     * base» diría que hay una referencia con la que comparar, y no la hay.
     */
    @Test
    fun laTransferenciaSinLineaBaseNoExplicaSuCuadro() {
        val card = TransferCard(
            points = listOf(
                TransferPoint(CardFixtures.measured(effective = 236.0, minutes = 600), 8, isBaseline = false),
                TransferPoint(CardFixtures.measured(effective = 244.0, minutes = 1200), 17, isBaseline = false),
            ),
            scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
        )
        show { CardTransfer(card = card) }

        nodes(plural(R.plurals.stats_card_transfer_baseline, 0)) shouldBe 0
        withClue("y con uno solo, la frase va en singular") {
            plural(R.plurals.stats_card_transfer_baseline, 1) shouldStartWith "1 punto es de la línea base"
        }
    }

    /**
     * Las tres maneras de que una ventana de retención esté vacía se dicen **distinto**: la que puede
     * puntuar y aún no tiene nada, la que no se ha pedido, y la que con su reparto no dará un punto jamás.
     * Enseñarlas igual sería decir «aún no hay datos» de una que nunca los tendrá, o —el error simétrico,
     * G315— declarar incapaz de medir a una que sí puede.
     */
    @Test
    fun lasTresVentanasVaciasDeRetencionSeDicenDistinto() {
        val card = RetentionCard(
            windows = listOf(
                RetentionWindowSeries.Measurable(
                    group = RetentionGroup(DelayBucket.IMMEDIATE, late = false),
                    points = emptyList(),
                    census = CardFixtures.census(),
                ),
                RetentionWindowSeries.BelowFloor(
                    group = RetentionGroup(DelayBucket.MIN_10, late = false),
                    census = null,
                    mostItemsPossible = 3,
                ),
                RetentionWindowSeries.NeverAsked(
                    group = RetentionGroup(DelayBucket.DAYS_7, late = false),
                    elapsedWithoutNotice = 2,
                ),
            ),
        )
        show { CardRetention(card = card) }

        compose.onNodeWithText(context.getString(R.string.stats_card_retention_measurable_empty)).assertExists()
        compose.onNodeWithText(context.getString(R.string.stats_card_retention_below_floor, 3, 4)).assertExists()
        compose.onNodeWithText(context.getString(R.string.stats_card_retention_never_asked)).assertExists()
        // El denominador de la única que lo tiene, y las citas que vencieron sin aviso, que son de la app.
        compose.onNodeWithText(
            context.getString(R.string.stats_card_retention_census, 4, 2, 1, 0, 0, 0, 1),
        ).assertExists()
        compose.onNodeWithText(plural(R.plurals.stats_card_retention_without_notice, 2)).assertExists()
    }

    /**
     * Las sondas respondidas tras releer su trozo en páginas (G596) no están en la curva, y la tarjeta **lo
     * dice**, con cuántas: sin la frase, la diferencia entre pedidas y respondidas se leería como sondas que
     * nadie contestó. Y **solo si las hay**: «0 se respondieron después de releer…» en cada ventana sería
     * ruido sobre algo que no pasó.
     */
    @Test
    fun lasSondasReleidasEnPaginasSeDicenConCuantas() {
        val card = RetentionCard(
            windows = listOf(
                RetentionWindowSeries.Measurable(
                    group = RetentionGroup(DelayBucket.HOURS_24, late = false),
                    points = emptyList(),
                    census = CardFixtures.census(answered = 1, unscored = 0, excluded = 0).copy(rereadInPages = 2),
                ),
            ),
        )
        show { CardRetention(card = card) }
        nodes(rereadInPages(2)) shouldBe 1
    }

    /**
     * Con una sola, que es lo más probable al principio, la frase concuerda: «1 se respondió… Sigue contada»,
     * y no «1 se respondieron… Siguen contadas». La forma plural no aparece.
     */
    @Test
    fun unaSolaSondaReleidaSeDiceEnSingular() {
        val card = RetentionCard(
            windows = listOf(
                RetentionWindowSeries.Measurable(
                    group = RetentionGroup(DelayBucket.HOURS_24, late = false),
                    points = emptyList(),
                    census = CardFixtures.census(answered = 1, unscored = 0, excluded = 0).copy(rereadInPages = 1),
                ),
            ),
        )
        show { CardRetention(card = card) }
        val singular = rereadInPages(1)
        singular shouldBe "1 se respondió después de releer su trozo en páginas: no entra en la curva, porque la " +
            "respuesta mediría también la relectura. Sigue contada entre las pedidas."
        nodes(singular) shouldBe 1
        nodes(context.resources.getQuantityString(R.plurals.stats_card_retention_reread_in_pages, 2, 1)) shouldBe 0
    }

    /** La otra mitad del caso de arriba: sin ninguna releída, la frase no sale, ni con un 0. */
    @Test
    fun sinSondasReleidasEnPaginasNoSeDiceNada() {
        val card = RetentionCard(
            windows = listOf(
                RetentionWindowSeries.Measurable(
                    group = RetentionGroup(DelayBucket.HOURS_24, late = false),
                    points = emptyList(),
                    census = CardFixtures.census(answered = 1, unscored = 0, excluded = 0),
                ),
            ),
        )
        show { CardRetention(card = card) }
        nodes(rereadInPages(0)) shouldBe 0
    }

    /** La nota de las sondas releídas en páginas con [count] dentro, en la forma que toca a [count]. */
    private fun rereadInPages(count: Int): String =
        context.resources.getQuantityString(R.plurals.stats_card_retention_reread_in_pages, count, count)

    /** La ventana que es una cita lleva el dentro/fuera de plazo pegado al nombre; la inmediata no. */
    @Test
    fun laVentanaConCitaLlevaSuPlazoEnElNombre() {
        val card = RetentionCard(
            windows = listOf(
                RetentionWindowSeries.Measurable(
                    group = RetentionGroup(DelayBucket.HOURS_24, late = true),
                    points = listOf(CardFixtures.retentionPoint(hours = 40, comprehension = 0.5, late = true)),
                    census = CardFixtures.census(answered = 1, unscored = 0, late = 1),
                ),
            ),
        )
        show { CardRetention(card = card) }

        compose.onNodeWithText(
            context.getString(
                R.string.stats_card_retention_out_of_time,
                context.getString(R.string.stats_card_retention_hours_24),
            ),
        ).assertExists()
        compose.onNodeWithText(plural(R.plurals.stats_card_retention_late, 1)).assertExists()
    }

    /** Sin fila de perfil no hay tres ceros: la tarjeta dice que no se han podido leer. */
    @Test
    fun elVolumenSinPerfilNoEnsenaNingunRecuento() {
        show { CardVolume(card = VolumeCard.NoProfile) }

        compose.onNodeWithText(context.getString(R.string.stats_card_volume_no_profile)).assertExists()
        nodes(context.getString(R.string.stats_card_volume_sessions)) shouldBe 0
    }

    /** Una barra sin media se queda vacía y dice «sin medir»: una barra de longitud cero diría otra cosa. */
    @Test
    fun unaBarraSinMediaDiceSinMedir() {
        val card = ModeComparisonCard(
            rows = listOf(
                ModeRow(
                    mode = ReadingMode.RSVP,
                    inColumns = false,
                    meanEffectiveWpm = null,
                    meanComprehensionRaw = null,
                    readings = 3,
                ),
            ),
            band = 0.4..0.5,
            difficultyFormulaId = "inflesz_v1",
            probes = 2,
        )
        show { CardModeComparison(card = card) }

        compose.onNodeWithText(context.getString(R.string.stats_card_unmeasured)).assertExists()
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.stats_card_readings, 3, 3)).assertExists()
        compose.onNodeWithText(
            context.getString(R.string.stats_card_modes_left_out, 0, 0, 0, 0, 2),
        ).assertExists()
    }

    /**
     * La cifra de una barra es una **velocidad efectiva** y la barra lo dice, con su unidad. «294 con 85 % de
     * comprensión» se lee como «leí a 294 WPM con un 85 % de comprensión»: ni 294 es el WPM al que se leyó
     * —ya lleva la comprensión multiplicada dentro— ni el 85 % es un factor que quede por aplicarle.
     *
     * Y dice **con qué fórmula** se midió, porque dos fórmulas no se promedian juntas: con una cambiada en
     * Ajustes, la misma lectura vale otra cosa y la barra se movería por un ajuste.
     */
    @Test
    fun laBarraDiceQueSuCifraEsVelocidadEfectivaYConQueFormula() {
        val card = ModeComparisonCard(
            rows = listOf(
                ModeRow(
                    mode = ReadingMode.RSVP,
                    inColumns = false,
                    meanEffectiveWpm = 294.0,
                    meanComprehensionRaw = 0.85,
                    readings = 9,
                ),
            ),
            band = 0.4..0.5,
            difficultyFormulaId = "inflesz_v1",
            scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
            otherScoreFormula = 1,
            unknownScoreFormula = 2,
        )
        show { CardModeComparison(card = card) }

        compose.onNodeWithText(
            context.getString(
                R.string.stats_card_modes_value,
                294,
                context.getString(R.string.stats_card_percent, 85),
            ),
        ).assertExists()
        compose.onNodeWithText(
            // El **nombre** de la fórmula, no su identificador: `chance_corrected_v1` es una clave
            // interna y en pantalla no dice nada. Se nombra como la nombra Ajustes.
            context.getString(
                R.string.stats_card_score_formula,
                context.getString(scoreFormulaLabel(ScoreFormula.CHANCE_CORRECTED)),
            ),
        ).assertExists()
        compose.onNodeWithText(
            context.getString(R.string.stats_card_score_formula_left_out, 1, 2),
        ).assertExists()
    }

    /**
     * Lo que una tarjeta no dibuja se escribe con **los cuatro huecos que su agregado calcula**. El quinto
     * —«sin velocidad para el eje»— solo lo rellena el gráfico de §8.1, y escribirlo aquí ponía un «0 sin
     * velocidad para el eje» dos líneas debajo de una frase que decía que sí las había.
     */
    @Test
    fun loQueNoSeDibujaNoEscribeUnHuecoQueNadieCalcula() {
        show { CardBacktracks(card = BacktrackCard(leftOut = LeftOutReadings(notMeasured = 3, inCount = 1))) }

        compose.onNodeWithText(context.getString(R.string.stats_card_left_out, 3, 0, 1, 0)).assertExists()
    }

    /**
     * Una dispersión sin puntos no dibuja dos ejes vacíos: dice que no hay nada y cuántas lecturas se
     * quedaron fuera por no tener fatiga declarada, que no van al 0.
     */
    @Test
    fun laFatigaSinNingunaDeclaracionNoDibujaEjesVacios() {
        show { CardFatigueVsSpeed(card = FatigueVsSpeedCard(points = emptyList(), withoutReport = 3)) }

        compose.onNodeWithText(context.getString(R.string.stats_card_fatigue_no_points)).assertExists()
        compose.onNodeWithText(plural(R.plurals.stats_card_fatigue_without_report, 3)).assertExists()
    }

    /**
     * La comprensión de una dispersión vive en el **sector del punto**, dentro del lienzo, y TalkBack no lo
     * lee; el extremo del eje —un WPM de resultado— sí se lee, porque es un `Text`. Así que el tramo de
     * comprensión va en la descripción del dibujo: sin él, quien no ve el gráfico oye un WPM sin su
     * comprensión, que es lo que P1 prohíbe (docs/00, docs/07 §8.3).
     */
    @Test
    fun laDescripcionDeUnaDispersionLlevaSuTramoDeComprension() {
        val card = FatigueVsSpeedCard(
            points = listOf(
                FatiguePoint(CardFixtures.measured(comprehension = 0.9), 2, 3, 1),
                FatiguePoint(CardFixtures.measured(comprehension = 0.55, sessionId = "s2"), 6, 7, 1),
            ),
        )
        show { CardFatigueVsSpeed(card = card) }

        val range = context.getString(
            R.string.stats_card_dot_range,
            // Del menor al mayor, que es el orden de la cadena («va del X al Y»): al revés diría
            // «del 90 % al 55 %», que no es un tramo.
            context.getString(R.string.stats_card_percent, 55),
            context.getString(R.string.stats_card_percent, 90),
        )
        val description =
            context.resources.getQuantityString(R.plurals.stats_card_fatigue_description, 2, 2, 0, range)
        // las dos dispersiones de la tarjeta —fatiga visual y mental— llevan la misma descripción
        compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size shouldBe 2
    }

    /**
     * El extremo que se rotula es el del **dibujo**, no el dato pelado: el eje tiene un mínimo para que una
     * sola medida diminuta no ocupe todo el alto, y es el caso normal de la retención de hoy —solo la ventana
     * inmediata tiene puntos y el retraso son minutos—. Rotularlo con el dato declara un eje que no existe.
     */
    @Test
    fun elExtremoDelEjeEsElDelDibujoYNoElDato() {
        val card = RetentionCard(
            windows = listOf(
                RetentionWindowSeries.Measurable(
                    group = RetentionGroup(DelayBucket.IMMEDIATE, late = false),
                    points = listOf(
                        CardFixtures.retentionPoint(
                            hours = 0,
                            comprehension = 0.8,
                            bucket = DelayBucket.IMMEDIATE,
                        ),
                    ),
                    census = CardFixtures.census(requested = 1, answered = 1, unscored = 0, excluded = 0),
                ),
            ),
        )
        show { CardRetention(card = card) }

        compose.onNodeWithText(context.getString(R.string.stats_card_retention_axis_x, 1.0)).assertExists()
        nodes(context.getString(R.string.stats_card_retention_axis_x, 0.0)) shouldBe 0
    }

    /**
     * El umbral de una exposición **no se escribe en milisegundos** en esta tarjeta, porque el agregado
     * guarda fotogramas y no su duración: se dice, y no se escribe un número con la unidad equivocada
     * (docs/04 §8.1). Los «6 ms» de la prueba son justo la mentira que se evita.
     */
    @Test
    fun elUmbralEnFotogramasNoSeEscribeComoMilisegundos() {
        val card = CardFixtures.drill(
            type = DrillType.NUMBER_FLASH,
            unit = ParameterUnit.FRAMES,
            values = listOf(6.0, 5.0, 4.0),
            leftOut = LeftOutPasses(timingNotValid = 1),
            powerSave = 2,
        )
        show { CardDrill(card = card) }

        compose.onNodeWithText(context.getString(R.string.stats_card_drill_axis_unreadable)).assertExists()
        listOf(6, 5, 4).forEach { frames ->
            nodes(context.getString(I18nR.string.drill_threshold_ms, frames)) shouldBe 0
        }
        // Lo que sí dice: que no hay ninguna lectura con la que comparar, y qué pasada deja fuera y por qué.
        compose.onNodeWithText(context.getString(R.string.stats_card_drill_no_reading)).assertExists()
        compose.onNodeWithText(
            context.getString(R.string.stats_card_drill_left_out, 1, 4, 1, 0, 0, 0, 0, 0, 0),
        ).assertExists()
        compose.onNodeWithText(plural(R.plurals.stats_card_drill_power_save, 2)).assertExists()
    }

    /** Un umbral en una unidad que sí se escribe —cifras— sale con su unidad y su tope. */
    @Test
    fun elUmbralEnCifrasSaleConSuUnidad() {
        val card = CardFixtures.drill(unit = ParameterUnit.DIGITS, values = listOf(5.5, 6.0, 6.5))
        show { CardDrill(card = card) }

        compose.onNodeWithText(
            context.getString(
                R.string.stats_card_drill_axis_threshold,
                context.getString(I18nR.string.drill_threshold_digits, 6.5),
            ),
        ).assertExists()
    }

    private companion object {
        /** Los dieciséis grupos de docs/10 §92b: cuatro familias de modo por cuatro de género. */
        const val CELLS = 16
    }
}
