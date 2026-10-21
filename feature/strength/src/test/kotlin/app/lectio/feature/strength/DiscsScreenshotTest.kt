package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthPreferences
import java.time.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Los discos y el peso corporal (capa E, G768, y capa C2a; maqueta «Discos»), en la tableta: los de la maqueta, medidos
 * con el mismo diámetro, con las cargas que su ancho no separa; unos medidos cuyo ancho separa todas; sin ninguna
 * medida, con lo que falta; uno abierto para editarlo, con una medida fuera de rango y «El mismo en todos»; el peso
 * corporal que ya no vale y uno fuera de rango; uno apuntado a la 1:00; y con la letra al 200 %. El peso dice entre qué
 * dos instantes vale (L2-10). Lo que el ancho separa lo calcula `DiscWidths`, el del motor: no se escribe a mano.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** Los de la maqueta: el ancho no separa 50 de 60 kg ni 80 de 90 (contrato C2a §5.3). */
    @Test
    fun losDiscosDeLaMaquetaConLasParejasQueNoSepara() {
        capture("discs", mockupDiscs())
    }

    /** Unos grosores con los que el ancho separa todas las cargas: «ninguna pareja». */
    @Test
    fun medidosYElAnchoLasSeparaTodas() {
        val discs = MOCKUP_DISCS.map { it.copy(thicknessMm = SEPARATED_MM.getValue(it.weightKg)) }
        capture("discs_separated", mockupDiscs().copy(discs = discs, widths = DiscsMapping.widths(20.0, discs)))
    }

    @Test
    fun editandoUnDiscoConUnaMedidaFueraDeRango() {
        val editor = DiscEditor(
            weightKg = 10.0,
            diameter = "45",
            thickness = "15",
            problem = EditProblem.ThicknessOutOfRange(5..120),
        )
        capture("discs_editing", mockupDiscs().copy(editing = editor))
    }

    /** El último peso, del 1 de septiembre a las 8:00, valía hasta el 8 a las 8:00 (L2-10); y uno fuera de rango. */
    @Test
    fun elPesoYaNoValeYUnoFueraDeRango() {
        capture(
            "discs_weight_stale",
            mockupDiscs().copy(
                bodyWeight = BodyWeightView.Stale(
                    kg = 72.5,
                    recordedAt = LocalDateTime.of(2026, 9, 1, 8, 0),
                    validFrom = LocalDateTime.of(2026, 8, 25, 8, 0),
                    validUntil = LocalDateTime.of(2026, 9, 8, 8, 0),
                ),
                weightInput = "300",
                weightProblem = WeightProblem.OutOfRange(30.0..250.0),
            ),
        )
    }

    /**
     * Apuntado a la 1:00, que en español es «a la 1:00» y no «a las»: el instante va en un plural por la hora (L2-10).
     */
    @Test
    fun elPesoApuntadoALaUna() {
        capture(
            "discs_weight_one_o_clock",
            mockupDiscs().copy(
                bodyWeight = BodyWeightView.Current(
                    kg = 72.5,
                    recordedAt = LocalDateTime.of(2026, 10, 12, 1, 0),
                    validFrom = LocalDateTime.of(2026, 10, 5, 1, 0),
                    validUntil = LocalDateTime.of(2026, 10, 19, 1, 0),
                ),
            ),
        )
    }

    /** El inventario de fábrica, sin ninguna medida: faltan el diámetro y el grosor de todos; el PC no lee la carga. */
    @Test
    fun sinPesoYSinMedidas() {
        val discs: List<DiscSpec> = StrengthPreferences.DEFAULT_DISCS
        capture(
            "discs_nothing",
            DiscsUiState(
                discs = discs,
                barKg = 20.0,
                widths = DiscsMapping.widths(20.0, discs),
                bodyWeight = BodyWeightView.None(validityDays = 7),
            ),
        )
    }

    @Test
    fun conLetraGrande() {
        capture("discs_large_font", mockupDiscs(), fontScale = LARGE_FONT_SCALE)
    }

    private fun capture(
        name: String,
        state: DiscsUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) { DiscsScreen(state = state, onIntent = {}) }
    }

    private companion object {
        /**
         * Unos grosores, en mm, con los que dos cargas distintas nunca ocupan casi lo mismo: unos 2,5 mm por kilo, así
         * que dos cargas de un lado separadas 5 kg difieren en unos 12 mm, más que la tolerancia de `DiscWidths`.
         */
        val SEPARATED_MM = mapOf(20.0 to 50, 15.0 to 38, 10.0 to 25, 5.0 to 13)
    }
}
