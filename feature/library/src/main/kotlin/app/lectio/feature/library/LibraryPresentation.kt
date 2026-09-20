package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.TextSource
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.genreLabel
import app.lectio.domain.LibraryEntry
import app.lectio.domain.LibraryFilter
import app.lectio.engine.ingest.QualityConfig
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.nextDown

/**
 * Los números de la presentación de la biblioteca, en un sitio y con nombre: cuándo la última
 * lectura se cuenta en días y cuándo se da su fecha, dónde están los cortes de dificultad y a
 * partir de qué calidad de extracción avisa la ficha (docs/05 §6 y §7).
 *
 * Los cortes de dificultad son los mismos que etiqueta `:core:ui` (`difficultyLabel`): si el
 * filtro cortara por otro sitio, un texto podría salir en «fácil» y llevar escrito «media».
 * `LibraryMappingTest` compara los dos tramo a tramo.
 */
data class LibraryPresentation(
    /** Hasta aquí la última lectura se dice en días («hace 3 días»); más atrás, con su fecha. */
    val relativeDays: Long = 30,
    /** Por debajo, fácil. */
    val easyBelow: Double = 0.35,
    /** Desde aquí, difícil. */
    val hardFrom: Double = 0.6,
    /**
     * Por debajo de esto la ficha avisa de la calidad de la extracción (docs/05 §7). Es el mismo
     * umbral con el que la sesión se marca (`SessionLifecycle.LOW_EXTRACTION_QUALITY`) y con el que
     * el informe dice `isLow`, y sale de un solo sitio, la data class de los parámetros de la
     * fórmula: esa fórmula está sin calibrar y va a revisarse con los PDF del usuario (el KDoc de
     * `QualityConfig`), y con el número escrito dos veces la pantalla avisaría por un lado y la
     * sesión se marcaría por otro.
     */
    val qualityWarnBelow: Double = QualityConfig.DEFAULT_LOW_THRESHOLD,
    /**
     * Lo que se espera a que el usuario deje de escribir antes de volver a consultar. Sin esto hay
     * una consulta por tecla; con esto, una por palabra. Solo afecta a la lista: lo que se escribe
     * y los chips se pintan al instante.
     */
    val searchDebounceMillis: Long = 150,
) {
    companion object {
        val DEFAULT = LibraryPresentation()
    }
}

/**
 * Los tres tramos del filtro de dificultad (docs/05 §6) sobre la dificultad compuesta
 * (docs/04 §5.3), que es una escala ordinal sin calibrar.
 */
enum class DifficultyBand {
    EASY,
    MEDIUM,
    HARD,
    ;

    /**
     * El intervalo que pide [LibraryFilter]. Es cerrado por los dos lados, así que el extremo
     * alto es el `double` inmediatamente anterior al corte: ningún texto cae en dos tramos.
     */
    fun range(presentation: LibraryPresentation): ClosedFloatingPointRange<Double> = when (this) {
        EASY -> 0.0..presentation.easyBelow.nextDown()
        MEDIUM -> presentation.easyBelow..presentation.hardFrom.nextDown()
        HARD -> presentation.hardFrom..1.0
    }

    /** La misma etiqueta que lleva cada texto: fácil, media, difícil. */
    @get:StringRes
    val label: Int
        get() = when (this) {
            EASY -> I18nR.string.difficulty_easy
            MEDIUM -> I18nR.string.difficulty_medium
            HARD -> I18nR.string.difficulty_hard
        }
}

/** De dónde salió el texto (docs/03 §2.1), traducido. */
@StringRes
internal fun sourceLabel(source: TextSource): Int = when (source) {
    TextSource.PASTED -> R.string.library_source_pasted
    TextSource.TXT -> R.string.library_source_txt
    TextSource.MARKDOWN -> R.string.library_source_markdown
    TextSource.PDF -> R.string.library_source_pdf
    TextSource.EPUB -> R.string.library_source_epub
    TextSource.CURATED -> R.string.library_source_curated
}

/**
 * La última lectura tal como se enseña: hoy, hace tantos días mientras sea reciente, y su fecha
 * cuando ya no lo es. null si nunca se leyó, que no es lo mismo que «hace mucho».
 *
 * El día se cuenta en la zona del dispositivo y no en la del reloj: «hoy» es el día del usuario.
 */
internal fun lastReadOf(
    at: Instant?,
    now: Instant,
    zone: ZoneId,
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
): LastRead? {
    if (at == null) return null
    val day = at.atZone(zone).toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(day, today)
    return when {
        days <= 0 -> LastRead.Today
        days <= presentation.relativeDays -> LastRead.DaysAgo(days.toInt())
        else -> LastRead.OnDate(day.toEpochDay())
    }
}

/** El día de [LastRead.OnDate] como fecha, para que la pantalla lo formatee con su idioma. */
internal fun LastRead.OnDate.date(): LocalDate = LocalDate.ofEpochDay(epochDay)

/** Un texto de la biblioteca traducido a lo que la lista pinta. */
internal fun LibraryEntry.toItem(
    now: Instant,
    zone: ZoneId,
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
): LibraryItem = LibraryItem(
    id = text.id,
    title = text.title,
    author = text.author?.takeIf { it.isNotBlank() },
    genre = genreLabel(text.genre),
    difficulty = text.difficultyScore.toFloat().coerceIn(0f, 1f),
    difficultyLabel = difficultyLabel(text.difficultyScore),
    chunksRead = chunksRead,
    chunkCount = chunkCount,
    finished = finished,
    readWholeBeforeChunks = readWholeBeforeChunks,
    lastRead = lastReadOf(lastReadAt, now, zone, presentation),
)

/** Lo que la pantalla ha elegido, traducido a lo que entiende el dominio (docs/05 §6). */
internal fun LibraryFilters.toDomain(presentation: LibraryPresentation = LibraryPresentation.DEFAULT): LibraryFilter =
    LibraryFilter(
        query = query.trim(),
        genres = genres,
        difficulty = difficulty?.range(presentation),
        unfinishedOnly = unfinishedOnly,
    )
