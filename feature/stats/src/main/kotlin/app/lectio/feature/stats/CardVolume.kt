package app.lectio.feature.stats

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.lectio.domain.VolumeCard
import java.time.Duration

/**
 * «Volumen» (docs/07 §8.2), deliberadamente la última tarjeta: sesiones, tiempo entrenado y palabras
 * procesadas, de los totales que suma el cierre de cada sesión (docs/03 §2.8).
 *
 * **Sin racha de días** (docs/10 §127d), y no por olvido: `VolumeCard` **no tiene el campo**, así que no se
 * puede pintar una. Una racha empuja a sesiones vacías solo por mantenerla, y una sesión vacía es un dato
 * malo en la serie.
 *
 * **Ningún WPM**: son recuentos, no resultados, y por eso esta es la única tarjeta del panel que no habla de
 * comprensión. Y sin fila de perfil no se enseñan tres ceros: `VolumeCard.NoProfile` es «no se ha podido
 * leer lo que suma cada cierre», no «no has entrenado nada» (docs/00 P1).
 */
@Composable
fun CardVolume(
    card: VolumeCard,
    modifier: Modifier = Modifier,
) {
    CardFrame(stringResource(R.string.stats_card_volume_title), modifier) {
        when (val volume = card) {
            VolumeCard.NoProfile ->
                Text(
                    stringResource(R.string.stats_card_volume_no_profile),
                    style = MaterialTheme.typography.bodyMedium,
                )

            is VolumeCard.Totals -> {
                CardFigure(
                    stringResource(R.string.stats_card_volume_sessions),
                    volume.sessions.toString(),
                )
                // toHours() y toMinutes() y no toMinutesPart(), que es de Java 9 y no está en el
                // azucarado de la biblioteca (minSdk 26): el resto se saca con un módulo.
                val active = Duration.ofMillis(volume.activeMillis)
                CardFigure(
                    stringResource(R.string.stats_card_volume_time),
                    stringResource(
                        R.string.stats_card_hours_minutes,
                        active.toHours(),
                        active.toMinutes() % MINUTES_PER_HOUR,
                    ),
                )
                CardFigure(
                    stringResource(R.string.stats_card_volume_words),
                    volume.words.toString(),
                )
                CardNote(stringResource(R.string.stats_card_volume_note))
            }
        }
    }
}

private const val MINUTES_PER_HOUR = 60
