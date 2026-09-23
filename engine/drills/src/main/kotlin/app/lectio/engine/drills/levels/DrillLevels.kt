package app.lectio.engine.drills.levels

import app.lectio.core.model.DrillType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Lo que un nivel fija de un ejercicio: lo que **no** mueve la escalera (docs/07 §4 y §5). La
 * escalera busca el umbral dentro de un nivel; el nivel cambia la tarea. Se congela en `DrillConfig`
 * con su nombre de tipo (`kind` en el JSON).
 *
 * Todos los valores son conjeturas 🟦 salvo los que cita docs/07 (las zonas A–G del campo visual).
 */
@Serializable
sealed interface LevelParams

/** Elemento distinto: [elements] palabras en fila, todas iguales menos una. */
@Serializable
@SerialName("oddOneOut")
data class OddOneOutLevel(
    val elements: Int,
    val minWordLength: Int,
    val maxWordLength: Int,
) : LevelParams

/** Palabra objetivo: se busca entre [slots] palabras (la objetivo y `slots − 1` distractoras). */
@Serializable
@SerialName("targetDetection")
data class TargetDetectionLevel(
    val slots: Int,
    val minWordLength: Int,
    val maxWordLength: Int,
) : LevelParams

/** Flash de números o de letras: la exposición fija; la escalera mueve la cantidad (docs/04 §8: 150 ms). */
@Serializable
@SerialName("symbolFlash")
data class SymbolFlashLevel(val exposureMillis: Int) : LevelParams

/**
 * Recuento: una serie de palabras de [itemMillis] cada una, en la que una sale [targetRepeats]
 * veces y ninguna otra más de [otherMaxRepeats].
 */
@Serializable
@SerialName("counting")
data class CountingLevel(
    val itemMillis: Int,
    val targetRepeats: Int,
    val otherMaxRepeats: Int,
    val minWordLength: Int,
    val maxWordLength: Int,
) : LevelParams

/** Flash de grupo: todas las palabras a la vez durante [exposureMillis]; la escalera mueve cuántas. */
@Serializable
@SerialName("wordGroup")
data class WordGroupLevel(
    val exposureMillis: Int,
    val minWordLength: Int,
    val maxWordLength: Int,
) : LevelParams

/**
 * Un nivel del campo visual (docs/07 §4, A–G). La palabra que se pregunta —la sonda— va siempre a la
 * excentricidad de la escalera; lo demás es carga alrededor:
 * - [oppositeFlanker]: otra palabra al otro lado, a la misma excentricidad si cabe (B en adelante);
 * - [centerWord]: una palabra sobre el punto de fijación (C y D);
 * - [wordsPerZone]: 2 = las zonas de los lados son grupos de dos palabras cortas, con la sonda en el
 *   extremo exterior del suyo (D, «grupos más amplios»);
 * - [fullLine]: la línea entera llena de palabras, con la sonda en su sitio (E, F y G).
 *
 * 🟦 En vertical cabe poco: con palabras de 6 caracteres de 2,4 mm, un móvil de 65 mm a 35 cm deja
 * unos 5,5° a la derecha. D usa palabras de hasta 4 letras y aun así empieza en unos 4° (lo que
 * ocupan el centro y el grupo), así que su escalera tiene pocas casillas; la pantalla lo dice.
 * E no reproduce las «varias fijaciones» del dibujo de docs/07 §4: es una línea completa con un
 * solo punto de fijación, porque el umbral es una excentricidad medida desde un punto. F es E con
 * menos exposición y G es E con más densidad (palabras más cortas y huecos de medio carácter).
 */
@Serializable
@SerialName("visualField")
data class VisualFieldLevel(
    val name: String,
    val oppositeFlanker: Boolean,
    val centerWord: Boolean,
    val wordsPerZone: Int,
    val fullLine: Boolean,
    val exposureMillis: Int,
    val minWordLength: Int,
    val maxWordLength: Int,
    /** El hueco entre dos palabras, en caracteres de `FieldGeometry.charWidthPx`. */
    val gapChars: Double,
) : LevelParams

/**
 * Columnas de palabras sueltas (docs/07 §4.1, docs/10 §119c): dos columnas de [rows] palabras; la
 * guía salta de una a otra al ritmo de la escalera. La separación crece con el nivel, como fracción
 * del ancho útil, y la guía se atenúa ([guideAlpha], de 1 a 0).
 */
@Serializable
@SerialName("columns")
data class ColumnLevel(
    val rows: Int,
    val separationFraction: Double,
    val guideAlpha: Double,
    val minWordLength: Int,
    val maxWordLength: Int,
) : LevelParams

/** Los niveles de cada ejercicio, como datos. El nivel 1 es el primero. */
object DrillLevels {
    private val ODD_ONE_OUT = listOf(
        OddOneOutLevel(elements = 4, minWordLength = 3, maxWordLength = 5),
        OddOneOutLevel(elements = 5, minWordLength = 4, maxWordLength = 6),
        OddOneOutLevel(elements = 6, minWordLength = 4, maxWordLength = 7),
        OddOneOutLevel(elements = 8, minWordLength = 5, maxWordLength = 8),
    )

    private val TARGET_DETECTION = listOf(
        TargetDetectionLevel(slots = 4, minWordLength = 3, maxWordLength = 6),
        TargetDetectionLevel(slots = 6, minWordLength = 3, maxWordLength = 6),
        TargetDetectionLevel(slots = 8, minWordLength = 4, maxWordLength = 7),
        TargetDetectionLevel(slots = 9, minWordLength = 4, maxWordLength = 7),
    )

    /** docs/04 §8: «cantidad de dígitos a 150 ms»; los niveles siguientes acortan la exposición 🟦. */
    private val SYMBOL_FLASH = listOf(
        SymbolFlashLevel(exposureMillis = 150),
        SymbolFlashLevel(exposureMillis = 120),
        SymbolFlashLevel(exposureMillis = 100),
        SymbolFlashLevel(exposureMillis = 80),
    )

    private val COUNTING = listOf(
        CountingLevel(itemMillis = 400, targetRepeats = 3, otherMaxRepeats = 2, minWordLength = 3, maxWordLength = 6),
        CountingLevel(itemMillis = 300, targetRepeats = 3, otherMaxRepeats = 2, minWordLength = 3, maxWordLength = 6),
        CountingLevel(itemMillis = 250, targetRepeats = 3, otherMaxRepeats = 2, minWordLength = 3, maxWordLength = 7),
        CountingLevel(itemMillis = 200, targetRepeats = 3, otherMaxRepeats = 2, minWordLength = 3, maxWordLength = 7),
    )

    private val WORD_GROUP = listOf(
        WordGroupLevel(exposureMillis = 500, minWordLength = 3, maxWordLength = 6),
        WordGroupLevel(exposureMillis = 400, minWordLength = 3, maxWordLength = 6),
        WordGroupLevel(exposureMillis = 300, minWordLength = 3, maxWordLength = 7),
        WordGroupLevel(exposureMillis = 200, minWordLength = 3, maxWordLength = 7),
    )

    private val VISUAL_FIELD = listOf(
        field("A", opposite = false, center = false, zone = 1, line = false, exposure = 150, maxLength = 6),
        field("B", opposite = true, center = false, zone = 1, line = false, exposure = 150, maxLength = 6),
        field("C", opposite = true, center = true, zone = 1, line = false, exposure = 150, maxLength = 6),
        field("D", opposite = true, center = true, zone = 2, line = false, exposure = 150, maxLength = 4),
        field("E", opposite = false, center = false, zone = 1, line = true, exposure = 150, maxLength = 6),
        field("F", opposite = false, center = false, zone = 1, line = true, exposure = 100, maxLength = 6),
        field("G", opposite = false, center = false, zone = 1, line = true, exposure = 150, maxLength = 4, gap = 0.5),
    )

    private val COLUMNS = listOf(
        ColumnLevel(rows = 5, separationFraction = 0.40, guideAlpha = 1.00, minWordLength = 3, maxWordLength = 7),
        ColumnLevel(rows = 5, separationFraction = 0.50, guideAlpha = 0.75, minWordLength = 3, maxWordLength = 7),
        ColumnLevel(rows = 5, separationFraction = 0.60, guideAlpha = 0.50, minWordLength = 3, maxWordLength = 7),
        ColumnLevel(rows = 5, separationFraction = 0.70, guideAlpha = 0.25, minWordLength = 3, maxWordLength = 7),
    )

    /** Los niveles de [type], del primero al último. */
    fun of(type: DrillType): List<LevelParams> = when (type) {
        DrillType.ODD_ONE_OUT -> ODD_ONE_OUT
        DrillType.TARGET_DETECTION -> TARGET_DETECTION
        DrillType.NUMBER_FLASH, DrillType.LETTER_FLASH -> SYMBOL_FLASH
        DrillType.COUNTING -> COUNTING
        DrillType.WORD_GROUP_FLASH -> WORD_GROUP
        DrillType.VISUAL_FIELD -> VISUAL_FIELD
        DrillType.COLUMN_SWITCH -> COLUMNS
    }

    /** Cuántos niveles tiene [type]. */
    fun count(type: DrillType): Int = of(type).size

    /** El nivel [level] (1…[count]) de [type]. */
    fun params(
        type: DrillType,
        level: Int,
    ): LevelParams {
        val levels = of(type)
        require(level in 1..levels.size) { "$type no tiene nivel $level: tiene ${levels.size}" }
        return levels[level - 1]
    }

    /** El nombre del nivel para enseñarlo: A–G en el campo visual, el número en los demás. */
    fun name(
        type: DrillType,
        level: Int,
    ): String = (params(type, level) as? VisualFieldLevel)?.name ?: level.toString()

    @Suppress("LongParameterList") // una fila de la tabla de docs/07 §4
    private fun field(
        name: String,
        opposite: Boolean,
        center: Boolean,
        zone: Int,
        line: Boolean,
        exposure: Int,
        maxLength: Int,
        gap: Double = 1.0,
    ) = VisualFieldLevel(
        name = name,
        oppositeFlanker = opposite,
        centerWord = center,
        wordsPerZone = zone,
        fullLine = line,
        exposureMillis = exposure,
        minWordLength = 3,
        maxWordLength = maxLength,
        gapChars = gap,
    )
}
