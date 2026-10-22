package app.lectio.feature.stats

import androidx.annotation.StringRes
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode

/*
 * Los nombres de las dos familias que forman un bucket (docs/10 §92b): las filas y las columnas del mapa
 * de calor de «Por género» y lo que nombra el bucket de «Velocidad sostenible».
 *
 * **Por qué aquí y no en `:core:ui`**, que es donde viven los nombres de los modos y de los géneros
 * (`Labels.kt`): ese fichero no es de esta tarea y el reparto de la fase lo deja fuera. La casa de estas
 * dos funciones es `:core:ui`, y el prefijo `card` es justo lo que hay que quitar al mudarlas.
 *
 * Las **cadenas** son las del selector de §8.1 (`stats_family_*` y `stats_genre_family_*`) y no unas
 * propias, y eso no es ahorro: dos tablas con dos nombres para la misma familia harían que el selector y el
 * mapa de calor llamaran distinto al mismo bucket en la misma pantalla.
 */

/** El nombre de una familia de modo (docs/10 §92b): lo que agrupa una curva, no un modo suelto. */
@StringRes
internal fun cardModeFamilyLabel(family: ModeFamily): Int = when (family) {
    ModeFamily.WORD_BY_WORD -> R.string.stats_family_word_by_word
    ModeFamily.CHUNKED -> R.string.stats_family_chunked
    ModeFamily.PACED_PAGE -> R.string.stats_family_paced_page
    ModeFamily.FREE_PAGE -> R.string.stats_family_free_page
}

/** El nombre de una familia de género (docs/10 §92b). */
@StringRes
internal fun cardGenreFamilyLabel(family: GenreFamily): Int = when (family) {
    GenreFamily.NARRATIVE -> R.string.stats_genre_family_narrative
    GenreFamily.INFORMATIVE -> R.string.stats_genre_family_informative
    GenreFamily.ARGUMENTATIVE -> R.string.stats_genre_family_argumentative
    GenreFamily.SPECIALIZED -> R.string.stats_genre_family_specialized
}

/**
 * El nombre de un modo (docs/07 §3), con **el texto en dos columnas aparte** de la lectura convencional
 * (docs/10 §119c, G90): se guarda con el modo 1 y no es la condición de control, así que no se llama como
 * ella.
 *
 * Repite la tabla de `StatsScreen.kt`, que es `private` y de otro fichero de esta fase, y **reutiliza sus
 * cadenas** (`stats_mode_*`, ya en los dos idiomas) justo para que los dos sitios no puedan nombrar el
 * mismo modo de dos maneras. La casa de esta tabla, el día que se unifique, es `:core:ui`.
 */
@StringRes
internal fun cardReadingModeLabel(
    mode: ReadingMode,
    inColumns: Boolean,
): Int = when (mode) {
    ReadingMode.CONVENTIONAL ->
        if (inColumns) R.string.stats_mode_conventional_columns else R.string.stats_mode_conventional

    ReadingMode.CONVENTIONAL_PACED -> R.string.stats_mode_conventional_paced
    ReadingMode.RSVP -> R.string.stats_mode_rsvp
    ReadingMode.RSVP_ORP -> R.string.stats_mode_rsvp_orp
    ReadingMode.CHUNKED -> R.string.stats_mode_chunked
    ReadingMode.GUIDED_FIXATIONS -> R.string.stats_mode_guided
    ReadingMode.PERIPHERAL_DRILL -> R.string.stats_mode_peripheral
    ReadingMode.SPEED_TEST -> R.string.stats_mode_speed_test
    ReadingMode.COMPREHENSION_TEST -> R.string.stats_mode_comprehension_test
    ReadingMode.ADAPTIVE -> R.string.stats_mode_adaptive
    ReadingMode.SKIMMING -> R.string.stats_mode_skimming
    // sin familia y fuera del panel (G578): no llega a ninguna tarjeta, y si llegara no se llamaría como otra
    ReadingMode.COMFORT -> R.string.stats_mode_comfort
}
