package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «Todas las sesiones» (capa E, G768), en la tableta: la lista entera con las filas de Fuerza —también la de una
 * sesión cuya grabación ya se borró de la tableta, con su estado propio—, y vacía. Como en Fuerza, **ninguna fila es
 * un resultado** (CLAUDE.md regla 2).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun todasLasSesiones() {
        val rows = listOf(
            row("a", LocalDateTime.of(2026, 10, 16, 18, 0), RowStatus.Pending(2_100_000_000), RowRegistry.PROVISIONAL),
            row("b", LocalDateTime.of(2026, 10, 14, 18, 2), RowStatus.VideoDeleted, RowRegistry.DEFINITIVE),
            row("c", LocalDateTime.of(2026, 10, 11, 19, 5), RowStatus.Received, RowRegistry.DEFINITIVE),
            row("d", LocalDateTime.of(2026, 10, 9, 18, 0), RowStatus.Received, RowRegistry.NOT_ANALYZED),
            row("e", LocalDateTime.of(2026, 10, 7, 20, 15), RowStatus.Lost, RowRegistry.NOT_ANALYZED),
            row("f", LocalDateTime.of(2026, 10, 2, 18, 30), RowStatus.VideoDeleted, RowRegistry.DEFINITIVE),
            // la cámara no dio imagen antes del primer fotograma: no se grabó nada, y no «Recibida por el PC» (L2-8)
            row("g", LocalDateTime.of(2026, 9, 30, 19, 0), RowStatus.NothingRecorded, RowRegistry.NOT_ANALYZED)
                .copy(durationMicros = null, interrupted = true),
        )
        capture("sessions_list", SessionsUiState(RecentSessions.Ready(rows)))
    }

    @Test
    fun sinNinguna() {
        capture("sessions_empty", SessionsUiState(RecentSessions.Ready(emptyList())))
    }

    private fun row(
        id: String,
        at: LocalDateTime,
        status: RowStatus,
        registry: RowRegistry,
    ) = SessionRow(
        id = id,
        startedAt = at,
        durationMicros = 2_460_000_000L,
        interrupted = false,
        status = status,
        registry = registry,
    )

    private fun capture(
        name: String,
        state: SessionsUiState,
    ) {
        compose.captureStrength(name) { SessionsScreen(state = state, onIntent = {}) }
    }
}
