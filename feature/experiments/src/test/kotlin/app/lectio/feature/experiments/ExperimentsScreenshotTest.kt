package app.lectio.feature.experiments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La lista de experimentos (docs/10 §156b): los cinco del catálogo con lo que se puede hacer con cada
 * uno, la lista con uno en curso —que es cuando no se puede preregistrar otro—, la ronda de
 * transferencia entera y a medias, y la lista con la letra al 200 % (docs/07 §10).
 *
 * **Ninguna captura enseña una medida.** De un experimento se ve cuántas sesiones lleva, no cómo van:
 * un WPM de resultado no viaja sin su comprensión (CLAUDE.md, regla 2). Y ninguna dice qué prueba es
 * cada lectura de una ronda (docs/10 §134c).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExperimentsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = TALL)
    fun losCincoDelCatalogoSinNadaPreregistrado() {
        capture("experiments_catalog", ready())
    }

    /** La misma en la tableta (G900): los cinco de dos en dos, cada tarjeta como en el móvil. */
    @Test
    @Config(qualifiers = TABLET_TALL)
    fun losCincoDelCatalogoSinNadaPreregistradoEnLaTableta() {
        capture("experiments_tablet", ready())
    }

    /** Con uno en curso, los ejecutables dicen por qué hoy no, y con el nombre del que está abierto. */
    @Test
    @Config(qualifiers = TALL)
    fun conUnExperimentoEnCursoNoSeOfrecePreregistrar() {
        capture("experiments_running", ready(runs = listOf(row(done = 5))))
    }

    /** Uno cerrado no bloquea: se puede preregistrar el siguiente. */
    @Test
    @Config(qualifiers = TALL)
    fun conUnExperimentoCerradoSeVuelveAOfrecer() {
        capture("experiments_closed", ready(runs = listOf(row(done = 24, closed = true))))
    }

    /** La ronda toca entera: es el único estado de la tarjeta que ofrece empezarla. */
    @Test
    @Config(qualifiers = TALL)
    fun laRondaDeTransferenciaQueToca() {
        capture("experiments_transfer_due", ready(transfer = TransferCard.Due(readings = 4, missing = null)))
    }

    /** La ronda toca y dos de sus lecturas se quedan fuera, cada una por su causa. */
    @Test
    @Config(qualifiers = TALL)
    fun laRondaDeTransferenciaAMedias() {
        capture(
            "experiments_transfer_partial",
            ready(transfer = TransferCard.Due(readings = 2, missing = TransferMissing(unsigned = 1, noText = 1))),
        )
    }

    /** Toca y no se puede hacer ninguna: se dice qué falta, sin decir de qué prueba. */
    @Test
    @Config(qualifiers = TALL)
    fun laRondaDeTransferenciaSinNingunTexto() {
        capture(
            "experiments_transfer_none",
            ready(transfer = TransferCard.Missing(TransferMissing(unsigned = 2, noText = 2))),
        )
    }

    @Test
    fun noSePudoLeerElEstado() {
        capture("experiments_failed", ExperimentsUiState(ExperimentsContent.Failed))
    }

    @Test
    @Config(qualifiers = TALL)
    fun elCatalogoConLetraGrande() {
        capture("experiments_catalog_large_font", ready(), fontScale = LARGE_FONT_SCALE)
    }

    private fun row(
        done: Int,
        closed: Boolean = false,
    ) = ExperimentsMapping.run(
        ExperimentSamples.run(endedAt = ExperimentSamples.AT.takeIf { closed }),
        ExperimentSamples.slots(done = done),
    )

    private fun ready(
        runs: List<RunRow> = emptyList(),
        transfer: TransferCard = TransferCard.NotDue(sessionsLeft = 3),
    ) = ExperimentsUiState(
        content = ExperimentsContent.Ready(
            catalog = ExperimentsMapping.catalog(),
            runs = runs,
            running = runs.firstOrNull { !it.closed },
            transfer = transfer,
        ),
    )

    private fun capture(
        name: String,
        state: ExperimentsUiState,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            LargeFont(fontScale) {
                LectioTheme(dynamicColor = false) {
                    ExperimentsScreen(state = state, onIntent = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** Una pantalla alta, con los demás cualificadores de la clase: el catálogo son cinco tarjetas. */
        const val TALL = "es-rES-w411dp-h2400dp-normal-long-notround-any-420dpi-keyshidden-nonav"
    }
}

/**
 * El tamaño de letra del sistema, emulado con la densidad: la escala de fuente no es un cualificador de
 * recursos (docs/07 §10, el patrón de `TrainScreenshotTest`).
 */
@Composable
internal fun LargeFont(
    fontScale: Float,
    content: @Composable () -> Unit,
) {
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) { content() }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
internal const val LARGE_FONT_SCALE = 2f

/** La tableta en vertical, alargada: la de las capturas de la biblioteca. */
private const val TABLET_TALL = "es-rES-w900dp-h2400dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
