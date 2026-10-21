package app.lectio.feature.strength

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.StrengthPreferences
import java.time.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Los discos, sus colores y el peso corporal (capa E, G768; maqueta «Discos»), en la tableta: los de la maqueta, con lo
 * que `DiscColors` dice de cada uno; uno abierto para editarlo, con una medida fuera de rango; «Fotografiar» con el
 * encuadre y su recuadro, sin imagen y sin permiso; el peso corporal que ya no vale y uno fuera de rango; uno apuntado
 * a la 1:00; y con la letra al 200 %. El peso dice entre qué dos instantes vale (L2-10). El encuadre es una caja gris:
 * Robolectric no tiene cámara.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun losDiscosDeLaMaqueta() {
        capture("discs", mockupDiscs())
    }

    @Test
    fun editandoUnDiscoConUnaMedidaFueraDeRango() {
        val editor = DiscEditor(
            weightKg = 10.0,
            name = "Verde medio",
            diameter = "34",
            thickness = "15",
            problem = EditProblem.ThicknessOutOfRange(5..120),
        )
        capture("discs_editing", mockupDiscs().copy(editing = editor))
    }

    @Test
    fun fotografiandoConElRecuadro() {
        capture("discs_photo", mockupDiscs().copy(photo = PhotoPane(5.0, ViewfinderState.SHOWING)))
    }

    @Test
    fun laCamaraNoDioImagen() {
        val photo = PhotoPane(5.0, ViewfinderState.SHOWING, problem = PhotoProblem.NO_IMAGE)
        capture("discs_photo_no_image", mockupDiscs().copy(photo = photo))
    }

    @Test
    fun fotografiarSinPermiso() {
        val photo = PhotoPane(5.0, ViewfinderState.PERMISSION_NEEDED)
        capture("discs_photo_permission", mockupDiscs().copy(photo = photo))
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

    @Test
    fun sinPesoYSinFotos() {
        capture(
            "discs_nothing",
            DiscsUiState(
                discs = DiscsMapping.rows(StrengthPreferences.DEFAULT_DISCS),
                barKg = 20.0,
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
        compose.captureStrength(name, fontScale) {
            DiscsScreen(
                state = state,
                onIntent = {},
                viewfinder = { modifier -> Box(modifier.background(Color(VIEWFINDER_GREY))) },
            )
        }
    }

    private companion object {
        /** El gris de la caja que hace de encuadre en las capturas. */
        const val VIEWFINDER_GREY = 0xFF55585E
    }
}
