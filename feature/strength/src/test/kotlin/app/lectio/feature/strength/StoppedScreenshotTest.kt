package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.UploadErrors
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «Sesión terminada» (G750; maqueta «Al parar»), en oscuro y en la tableta: el PC la tiene entera por el directo o por
 * la subida; falta subirla y se está subiendo, con su barra; falta y el PC no responde; falta, paró la batería y la
 * última subida no cuadró; espera a que suba otra; perdida tras cerrarse mal; y una que no se pudo leer.
 *
 * En todas las que tienen sesión: «sin analizar» junto a la duración, que todavía no se analiza, y que la grabación se
 * queda en la tableta (contrato §4.3).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoppedScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elPcLaTieneEnteraPorElDirecto() {
        capture("stopped_not_needed", StoppedUiState(ready(uploadState = StrengthUploadState.NOT_NEEDED)))
    }

    @Test
    fun elPcLaTieneEnteraPorLaSubida() {
        capture("stopped_done", StoppedUiState(ready(uploadState = StrengthUploadState.DONE)))
    }

    @Test
    fun faltaSubirlaYSeEstaSubiendo() {
        capture(
            "stopped_uploading",
            StoppedUiState(ready(liveGapCount = 4), UploadLine.Uploading(1_200_000_000, 3_400_000_000)),
        )
    }

    @Test
    fun faltaSubirlaYElPcNoResponde() {
        capture(
            "stopped_no_pc",
            StoppedUiState(ready(linkMode = StrengthLinkMode.OFFLINE), UploadLine.NoPc(PcState.Unreachable)),
        )
    }

    @Test
    fun laParoLaBateriaYLaUltimaSubidaNoCuadro() {
        capture(
            "stopped_battery_last_error",
            StoppedUiState(
                ready(endReason = StrengthEndReason.INTERRUPTED_BATTERY, lastError = UploadErrors.MISMATCH),
                UploadLine.Idle,
            ),
        )
    }

    @Test
    fun esperaASuTurno() {
        capture("stopped_queued", StoppedUiState(ready(), UploadLine.Queued))
    }

    @Test
    fun perdidaTrasCerrarseMal() {
        capture(
            "stopped_lost",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.LOST,
                    endReason = StrengthEndReason.INTERRUPTED_PROCESS,
                    durationMicros = null,
                    fileBytes = null,
                ),
            ),
        )
    }

    /** Con la letra del sistema al 200 % (doc. 07 §10): la barra de la subida y «Volver a Fuerza» siguen a mano. */
    @Test
    fun conLaLetraGrande() {
        capture(
            "stopped_large_font",
            StoppedUiState(ready(liveGapCount = 4), UploadLine.Uploading(1_200_000_000, 3_400_000_000)),
            fontScale = LARGE_FONT_SCALE,
        )
    }

    @Test
    fun noSePudoLeer() {
        capture("stopped_missing", StoppedUiState(StoppedContent.Missing))
    }

    @Suppress("LongParameterList") // cada parte de la sesión con su nombre; cada captura pone solo las suyas
    private fun ready(
        uploadState: StrengthUploadState = StrengthUploadState.PENDING,
        endReason: StrengthEndReason = StrengthEndReason.USER_STOPPED,
        linkMode: StrengthLinkMode = StrengthLinkMode.LIVE,
        liveGapCount: Int = 0,
        lastError: String? = null,
        durationMicros: Long? = 2_460_000_000L,
        fileBytes: Long? = 3_400_000_000L,
    ) = StoppedContent.Ready(
        durationMicros = durationMicros,
        endReason = endReason,
        linkMode = linkMode,
        liveGapCount = liveGapCount,
        uploadState = uploadState,
        lastError = lastError,
        fileBytes = fileBytes,
    )

    private fun capture(
        name: String,
        state: StoppedUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) { StoppedScreen(state = state, onIntent = {}) }
    }
}
