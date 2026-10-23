package app.lectio.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/*
 * Cómo dicen las pantallas de la fuerza las duraciones, los tamaños y las fechas (fase 12, G807). La parte que decide
 * —en qué unidad va cada cosa y cómo se redondea— es pura y tiene sus tests; la que pone las palabras lee las cadenas.
 */

/** Una duración partida como la dicen las pantallas: segundos por debajo del minuto, minutos, y horas con minutos. */
internal sealed interface DurationParts {
    data class Seconds(val seconds: Long) : DurationParts

    data class Minutes(val minutes: Long) : DurationParts

    data class Hours(
        val hours: Long,
        val minutes: Long,
    ) : DurationParts
}

/**
 * [micros] partidos, **redondeando hacia abajo**: 41 min 59 s son «41 min», como en un cronómetro, y nunca se dice más
 * de lo que se grabó. Un negativo —no debería llegar ninguno— cuenta como cero.
 */
internal fun durationParts(micros: Long): DurationParts {
    val seconds = micros.coerceAtLeast(0) / MICROS_PER_SECOND
    return when {
        seconds < SECONDS_PER_MINUTE -> DurationParts.Seconds(seconds)
        seconds < SECONDS_PER_HOUR -> DurationParts.Minutes(seconds / SECONDS_PER_MINUTE)
        else -> DurationParts.Hours(seconds / SECONDS_PER_HOUR, seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE)
    }
}

/**
 * El tiempo grabado que corre en la pantalla de grabación: «0:00», «23:15», «1:02:03». Hacia abajo, como
 * [durationParts], y «0:00» antes del primer fotograma ([micros] nulo), que es cuando todavía no se ha grabado nada.
 * Son cifras y no palabras, así que no va en las cadenas: se leen igual en los dos idiomas.
 */
internal fun elapsedClock(micros: Long?): String {
    val seconds = (micros ?: 0).coerceAtLeast(0) / MICROS_PER_SECOND
    val hours = seconds / SECONDS_PER_HOUR
    val minutes = seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE
    val rest = seconds % SECONDS_PER_MINUTE
    return if (hours > 0) {
        "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, rest)
    } else {
        "%d:%02d".format(Locale.ROOT, minutes, rest)
    }
}

/** La unidad de un tamaño de fichero. */
internal enum class SizeUnit {
    MB,
    GB,
}

/** Un tamaño listo para decirlo: la cifra con el separador decimal del idioma y su unidad. */
internal data class SizeParts(
    val amount: String,
    val unit: SizeUnit,
)

/**
 * [bytes] en **unidades decimales** (1 GB = 10⁹ bytes), las mismas del «4 GB» de `StrengthPreflight.MIN_FREE_BYTES`:
 * por debajo de 10 MB, megas con un decimal; hasta 1 GB, megas sin decimales; desde 1 GB, gigas con uno. Redondeado
 * hacia abajo, como las duraciones: una subida a medias no dice nunca que lleva más de lo que lleva, y «3,4 de 3,4 GB»
 * solo sale con todo enviado o casi. El decimal de abajo es para que una grabación corta no se lea como la mitad: sin
 * él, 1,98 MB salían como «1 MB» (visto en el emulador el 17-10-2026).
 */
internal fun sizeParts(
    bytes: Long,
    locale: Locale,
): SizeParts {
    val safe = bytes.coerceAtLeast(0)
    return when {
        safe < BYTES_PER_MB * ONE_DECIMAL_BELOW_MB -> SizeParts(oneDecimal(safe, BYTES_PER_MB, locale), SizeUnit.MB)
        safe < BYTES_PER_GB -> SizeParts(wholeUnits(safe, BYTES_PER_MB, locale), SizeUnit.MB)
        else -> SizeParts(oneDecimal(safe, BYTES_PER_GB, locale), SizeUnit.GB)
    }
}

/** [bytes] entre [unit], sin decimales y hacia abajo. */
private fun wholeUnits(
    bytes: Long,
    unit: Long,
    locale: Locale,
): String = NumberFormat.getIntegerInstance(locale).format(bytes / unit)

/** [bytes] entre [unit], con un decimal y hacia abajo. */
private fun oneDecimal(
    bytes: Long,
    unit: Long,
    locale: Locale,
): String {
    val value = BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(unit), 1, RoundingMode.DOWN)
    val format = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }
    return format.format(value)
}

/**
 * Unos kilos como se dicen, con el separador decimal del idioma y sin ceros de más: «100», «72,5», «22,25». Los discos
 * de 1,25 kg dan cuartos de kilo, así que caben dos decimales; no se redondea nada que pese algo.
 */
internal fun kgAmount(
    kg: Double,
    locale: Locale,
): String = NumberFormat.getNumberInstance(locale).apply {
    minimumFractionDigits = 0
    maximumFractionDigits = KG_DECIMALS
}.format(kg)

/**
 * Una cantidad **entera y hacia abajo**, como las duraciones: la velocidad media de la barra en cm/s y, desde la C2
 * (segunda entrega), el recorrido en cm. Lo que mide la cámara de frente, con un disco a tres metros como escala, no da
 * para décimas, y redondear hacia arriba diría más de lo que se midió: 41,9 son «41», y 52,9, «52».
 */
internal fun wholeAmount(
    value: Double,
    locale: Locale,
): String = NumberFormat.getIntegerInstance(locale).apply { roundingMode = RoundingMode.DOWN }.format(value)

/**
 * Unos milímetros en centímetros, con un decimal solo si lo tiene: 450 mm son «45», y 35 mm, «3,5». Exacto: un
 * milímetro es un decimal de centímetro, así que no se redondea nada.
 */
internal fun centimetresAmount(
    mm: Int,
    locale: Locale,
): String = NumberFormat.getNumberInstance(locale).apply {
    minimumFractionDigits = 0
    maximumFractionDigits = 1
}.format(BigDecimal.valueOf(mm.toLong(), 1))

/**
 * Una pausa en segundos, con un decimal solo si lo tiene y hacia abajo, como las duraciones: 15 000 ms son «15», y
 * 12 500 ms, «12,5».
 */
internal fun secondsAmount(
    millis: Int,
    locale: Locale,
): String = NumberFormat.getNumberInstance(locale).apply {
    minimumFractionDigits = 0
    maximumFractionDigits = 1
    roundingMode = RoundingMode.DOWN
}.format(BigDecimal.valueOf(millis.toLong(), MILLIS_SCALE))

private const val KG_DECIMALS = 2

/** Los milisegundos son segundos con tres decimales. */
private const val MILLIS_SCALE = 3

/** Por debajo de cuántos megas el tamaño lleva un decimal. */
private const val ONE_DECIMAL_BELOW_MB = 10L

/** Los gigas enteros de [bytes], hacia abajo: el «4 GB» del aviso de espacio, que es un umbral y no una medida. */
internal fun wholeGigabytes(bytes: Long): Long = bytes.coerceAtLeast(0) / BYTES_PER_GB

/** «41 min», «45 s», «1 h 05 min»; «duración sin medir» sin dato. */
@Composable
internal fun durationText(micros: Long?): String = when (val parts = micros?.let(::durationParts)) {
    null -> stringResource(R.string.strength_duration_unknown)
    is DurationParts.Seconds -> stringResource(R.string.strength_duration_seconds, parts.seconds)
    is DurationParts.Minutes -> stringResource(R.string.strength_duration_minutes, parts.minutes)
    is DurationParts.Hours -> stringResource(R.string.strength_duration_hours, parts.hours, parts.minutes)
}

/** «100 kg», «72,5 kg». */
@Composable
internal fun kgText(kg: Double): String = stringResource(R.string.strength_kg, kgAmount(kg, screenLocale()))

/** «15 s», «12,5 s». */
@Composable
internal fun secondsText(millis: Int): String =
    stringResource(R.string.strength_seconds, secondsAmount(millis, screenLocale()))

/** «120 MB», «3,4 GB». */
@Composable
internal fun sizeText(bytes: Long): String {
    val parts = sizeParts(bytes, screenLocale())
    return when (parts.unit) {
        SizeUnit.MB -> stringResource(R.string.strength_size_mb, parts.amount)
        SizeUnit.GB -> stringResource(R.string.strength_size_gb, parts.amount)
    }
}

/** El día y la hora con el idioma de la pantalla: «16 oct 2026, 18:00», «Oct 16, 2026, 6:00 PM». */
@Composable
internal fun startedText(at: LocalDateTime): String = at.format(
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(screenLocale()),
)

/** El día entero, con el idioma de la pantalla y la primera en mayúscula: «Martes, 14 de octubre de 2026». */
@Composable
internal fun longDateText(at: LocalDate): String =
    at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(screenLocale())).capitalized()

/** Un día, como en una lista: «12 oct 2026», «Oct 12, 2026». */
@Composable
internal fun dateText(at: LocalDate): String =
    at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(screenLocale()))

/** La hora de pared: «18:02», «6:02 PM». */
@Composable
internal fun timeText(at: LocalDateTime): String =
    at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(screenLocale()))

/**
 * El idioma de la app, no el de la JVM: en el móvil son el mismo, pero el segundo no lo elige el usuario (como en la
 * biblioteca).
 */
@Composable
internal fun screenLocale(): Locale = LocalContext.current.resources.configuration.locales[0]

private const val MICROS_PER_SECOND = 1_000_000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
private const val BYTES_PER_MB = 1_000_000L
private const val BYTES_PER_GB = 1_000_000_000L
