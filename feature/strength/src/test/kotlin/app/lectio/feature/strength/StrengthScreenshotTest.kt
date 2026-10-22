package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.domain.strength.PcState
import java.time.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La sección de la fuerza antes de grabar (G807; maquetas «La sección» y «Sin PC»), en la tableta: con el PC
 * respondiendo y las cinco formas de estar una grabación —recibida, subiéndose, pendiente e interrumpida, perdida y,
 * desde la capa E, borrada de la tableta con sus clips en el PC—, con «Panel», «Ver todas» y la entrada a los discos;
 * sin PC, con poca batería y poco espacio; sin emparejar; sin permiso de cámara y con Android sin preguntar ya; con la
 * cámara que no se abrió y «Grabar» que falló; empezando; con la letra al 200 % (docs/07 §10); y en un móvil.
 *
 * **Ninguna enseña un resultado**: de cada sesión se ve su fecha, lo que duró el vídeo con su registro —definitivo,
 * provisional o «sin analizar»— y dónde está la grabación (CLAUDE.md regla 2). El encuadre es una caja vacía:
 * Robolectric no tiene cámara.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrengthScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun conElPcRespondiendoYLasUltimasSesiones() {
        capture("strength_live", live())
    }

    @Test
    fun sinPcConPocaBateriaYPocoEspacio() {
        capture(
            "strength_without_pc",
            StrengthUiState(
                viewfinder = ViewfinderState.OPENING,
                pc = PcState.Unreachable,
                battery = BatteryView(percent = 31, charging = false, low = true),
                lowStorage = true,
                recent = RecentSessions.Ready(emptyList()),
            ),
        )
    }

    @Test
    fun sinEmparejarYCargando() {
        capture(
            "strength_not_paired",
            live().copy(pc = PcState.NotPaired, battery = BatteryView(percent = 64, charging = true, low = false)),
        )
    }

    @Test
    fun sinPermisoDeCamaraMientrasSePreguntaAlPc() {
        capture(
            "strength_permission_needed",
            live().copy(
                viewfinder = ViewfinderState.PERMISSION_NEEDED,
                pc = null,
                battery = BatteryView(percent = null, charging = false, low = false),
            ),
        )
    }

    @Test
    fun androidYaNoPreguntaYElTokenNoVale() {
        capture("strength_blocked", live().copy(viewfinder = ViewfinderState.BLOCKED, pc = PcState.WrongToken))
    }

    @Test
    fun laCamaraNoSeAbrioYGrabarFallo() {
        capture(
            "strength_start_failed",
            live().copy(
                viewfinder = ViewfinderState.UNAVAILABLE,
                pc = PcState.NotLocal,
                startFailure = StartFailure.CAMERA,
            ),
        )
    }

    /** El PC de pega: responde, se graba con directo («Grabar»), y la tarjeta avisa de lo que no hace con él (L4-2). */
    @Test
    fun elPcEnModoDePrueba() {
        capture("strength_replay", live().copy(pc = PcState.Replay))
    }

    /** El 403 del PC: no admite la red de la tableta, y se arregla en el PC (L4-3). */
    @Test
    fun elPcNoAdmiteLaRedDeLaTableta() {
        capture("strength_network_rejected", live().copy(pc = PcState.NetworkRejected))
    }

    @Test
    fun empezando() {
        capture("strength_starting", live().copy(starting = true))
    }

    /** Sin las medidas de los discos (capa C2a): debajo de «Grabar», que el PC no leerá la carga. No impide nada. */
    @Test
    fun faltanMedidasDeLosDiscos() {
        capture("strength_discs_missing", live().copy(discsWarning = DiscsWarning.MISSING))
    }

    @Test
    fun conLetraGrande() {
        capture("strength_large_font", live(), fontScale = LARGE_FONT_SCALE)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun enUnMovil() {
        capture("strength_phone", live())
    }

    private fun live() = StrengthUiState(
        viewfinder = ViewfinderState.SHOWING,
        pc = PcState.Responds,
        battery = BatteryView(percent = 78, charging = false, low = false),
        recent = RecentSessions.Ready(
            listOf(
                row("a", LocalDateTime.of(2026, 10, 14, 18, 30), RowStatus.Received)
                    .copy(registry = RowRegistry.DEFINITIVE),
                row("b", LocalDateTime.of(2026, 10, 11, 19, 5), RowStatus.Uploading(1_200_000_000, 3_400_000_000))
                    .copy(registry = RowRegistry.PROVISIONAL),
                row("c", LocalDateTime.of(2026, 10, 9, 18, 0), RowStatus.Pending(2_100_000_000), interrupted = true),
                row("d", LocalDateTime.of(2026, 10, 7, 20, 15), RowStatus.Lost, interrupted = true, micros = null),
                // la grabación, ya borrada de la tableta con el registro definitivo y sus clips en el PC (capa E)
                row("e", LocalDateTime.of(2026, 10, 2, 18, 30), RowStatus.VideoDeleted)
                    .copy(registry = RowRegistry.DEFINITIVE),
            ),
        ),
    )

    private fun row(
        id: String,
        at: LocalDateTime,
        status: RowStatus,
        interrupted: Boolean = false,
        micros: Long? = 2_460_000_000L,
    ) = SessionRow(id = id, startedAt = at, durationMicros = micros, interrupted = interrupted, status = status)

    private fun capture(
        name: String,
        state: StrengthUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) {
            StrengthScreen(state = state, onIntent = {}, viewfinder = {})
        }
    }
}
