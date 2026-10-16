package app.lectio.feature.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.domain.ModeComparisonCard
import app.lectio.domain.ModeRow
import kotlin.math.roundToInt

/**
 * «Comparación de modos» (docs/07 §8.2): barras de **velocidad efectiva** por modo, con «texto en dos
 * columnas» como barra propia (G90).
 *
 * La velocidad efectiva es `wpm × comprensión` (docs/04 §7.2) y **no existe sin comprensión medida**, así
 * que esta tarjeta no puede saltarse la regla 2 ni queriendo; aun así cada barra lleva su comprensión media
 * escrita al lado, porque una barra sola no dice de qué está hecha. La etiqueta 🟦 de P2 que docs/07 §7.2
 * exige —la velocidad efectiva es una idea de esta app, no una medida reconocida— la pone el anfitrión una
 * vez debajo de las cuatro tarjetas de lecturas, y no cada tarjeta: tres veces la misma etiqueta seguida se
 * lee como decoración.
 *
 * Y lleva **su denominador y lo que deja fuera**, que es de lo que trata el proyecto: la banda de
 * dificultad en la que se comparan las lecturas y con qué fórmula se midió, cuántas quedan fuera de la
 * banda, cuántas no congelaron la dificultad de su trozo, cuántas son de otra fórmula o de fórmula
 * desconocida, y cuántas fueron **sondeos** —que leen por encima del techo a propósito y no describen el
 * punto de operación (docs/04 §6.5)—. Debajo, cuántas lecturas lleva cada barra: cuatro no deciden nada.
 */
@Composable
fun CardModeComparison(
    card: ModeComparisonCard,
    modifier: Modifier = Modifier,
) {
    val top = card.rows.mapNotNull { it.meanEffectiveWpm }.maxOrNull() ?: 0.0
    CardFrame(stringResource(R.string.stats_card_modes_title), modifier) {
        val band = card.band
        if (band == null || card.rows.isEmpty()) {
            // Ni una barra a 0: no hay ninguna lectura equiparable, que no es lo mismo que comparar y
            // salir empatados (docs/07 §8.3).
            Text(
                stringResource(R.string.stats_card_modes_no_band),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            CardNote(
                stringResource(
                    R.string.stats_card_modes_band,
                    band.start,
                    band.endInclusive,
                    // El nombre de la escala, no su clave: la fila guarda `DIFFICULTY_1` y eso en
                    // pantalla no dice nada (el mismo criterio que `scoreFormulaLabel`).
                    card.difficultyFormulaId
                        ?.let { stringResource(difficultyFormulaLabel(it)) }
                        ?: stringResource(R.string.stats_card_formula_unknown),
                ),
            )
            card.rows.forEach { ModeBar(row = it, top = top) }
            CardNote(stringResource(R.string.stats_card_modes_few_readings))
        }
        CardNote(
            stringResource(
                R.string.stats_card_modes_left_out,
                card.outsideBand,
                card.withoutSegmentDifficulty,
                card.otherFormula,
                card.unknownFormula,
                card.probes,
            ),
        )
        ScoreFormulaNote(card.scoreFormulaId, card.otherScoreFormula, card.unknownScoreFormula)
        LeftOutNote(card.leftOut)
    }
}

/**
 * Una barra: el modo, su velocidad efectiva media **con su comprensión media al lado** y sobre cuántas
 * lecturas va. Sin media —ninguna lectura equiparable de ese modo— la barra se queda vacía y dice «sin
 * medir»: una barra de longitud cero se lee como «este modo rinde cero».
 *
 * La cifra **dice qué magnitud es**: es una velocidad efectiva, que ya lleva la comprensión multiplicada
 * dentro (docs/04 §7.2). Escrita como «294 con 85 % de comprensión» se leía como «leí a 294 WPM con un 85 %
 * de comprensión», que son dos cosas que no son: 294 no es el WPM al que se leyó, y el 85 % no es un
 * factor que haya que volver a aplicarle.
 */
@Composable
private fun ModeBar(
    row: ModeRow,
    top: Double,
) {
    val effective = row.meanEffectiveWpm
    val comprehension = row.meanComprehensionRaw
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // El modo encima y la cifra debajo, y no en la misma fila como en CardFigure: la cifra de esta tarjeta
        // es larga («velocidad efectiva 248 WPM, comprensión 88 %»), y en una fila dejaba al nombre del modo
        // sin sitio, partido sílaba a sílaba («Lect / ura / con / ven / cion / al»).
        Text(
            stringResource(cardReadingModeLabel(row.mode, row.inColumns)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            if (effective == null || comprehension == null) {
                unmeasuredText()
            } else {
                stringResource(
                    R.string.stats_card_modes_value,
                    effective.roundToInt(),
                    percentText(comprehension),
                )
            },
            style = MaterialTheme.typography.titleSmall,
        )
        if (effective != null && top > 0.0) {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        // el suelo deja ver la barra de una media que sale muy baja; el número va al lado
                        .fillMaxWidth((effective / top).toFloat().coerceIn(MIN_BAR_FRACTION, 1f))
                        .height(BAR_HEIGHT)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
        CardNote(pluralStringResource(R.plurals.stats_card_readings, row.readings, row.readings))
    }
}

private const val MIN_BAR_FRACTION = 0.02f
private val BAR_HEIGHT = 10.dp
