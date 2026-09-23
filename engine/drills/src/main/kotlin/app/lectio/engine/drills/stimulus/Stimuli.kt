package app.lectio.engine.drills.stimulus

import app.lectio.engine.drills.field.Side
import java.util.Locale

/**
 * Lo que enseña un ensayo, para que la pantalla lo dibuje y para guardarlo. [description] es la
 * descripción legible y reproducible que va a `drill_trial.stimulus`: con ella, la semilla y el
 * `wordPoolId` se sabe exactamente qué se vio. Los números van con punto decimal, sin depender del
 * idioma del teléfono.
 *
 * Qué se dibuja en cada fase de la línea temporal: la fijación y la máscara, siempre las mismas; el
 * estímulo *i* de la serie, lo que diga cada tipo.
 */
sealed interface DrillStimulus {
    val description: String
}

/**
 * Una fila de palabras a la vez (un solo estímulo): el elemento distinto y la palabra objetivo. En
 * la palabra objetivo, [target] se enseña **antes** del ensayo, fuera de la línea temporal, y la fila
 * lleva la objetivo en una posición y distractoras en las demás.
 */
data class WordRowStimulus(
    val words: List<String>,
    val target: String? = null,
) : DrillStimulus {
    override val description: String
        get() = (target?.let { "target=$it;" } ?: "") + "words=" + words.joinToString(" ")
}

/** Cifras o letras a la vez (un solo estímulo), que se enseñan separadas por espacios: `4 7 2 9 1`. */
data class SymbolStimulus(val symbols: String) : DrillStimulus {
    /** Como se dibuja. */
    val spaced: String get() = symbols.toList().joinToString(" ")

    override val description: String get() = "symbols=$symbols"
}

/** Una serie de palabras: el estímulo *i* de la línea temporal enseña `words[i]` (el recuento). */
data class WordSeriesStimulus(val words: List<String>) : DrillStimulus {
    override val description: String get() = "series=" + words.joinToString(" ")
}

/** Un grupo de palabras a la vez (un solo estímulo): el flash de grupo. */
data class WordGroupStimulus(val words: List<String>) : DrillStimulus {
    override val description: String get() = "group=" + words.joinToString(" ")
}

/**
 * Una palabra del campo visual, colocada por su centro: [offsetPx] píxeles a la derecha (positivo)
 * o a la izquierda (negativo) del punto de fijación, que es [eccentricityDeg] grados con signo.
 */
data class FieldWord(
    val text: String,
    val offsetPx: Double,
    val eccentricityDeg: Double,
)

/**
 * El campo visual (un solo estímulo): las palabras de la pantalla, con la sonda en [probeIndex]. La
 * pregunta es por la sonda, a su lado y a su excentricidad; lo demás es la carga del nivel.
 *
 * @property fixationXPx dónde va el punto de fijación, desde el borde izquierdo de la superficie.
 */
data class FieldStimulus(
    val levelName: String,
    val fixationXPx: Double,
    val side: Side,
    val eccentricityDeg: Double,
    val words: List<FieldWord>,
    val probeIndex: Int,
) : DrillStimulus {
    init {
        require(probeIndex in words.indices) { "la sonda no está entre las palabras" }
    }

    val probe: FieldWord get() = words[probeIndex]

    override val description: String
        get() = "level=$levelName;side=$side;ecc=${fmt(eccentricityDeg)};probe=$probeIndex;words=" +
            words.joinToString(",") { "${it.text}@${signed(it.offsetPx)}px" }
}

/**
 * Las columnas de palabras sueltas (una serie): dos columnas de [rows] palabras, en orden de lectura
 * (fila 1 izquierda, fila 1 derecha, fila 2 izquierda…). El estímulo *i* de la línea temporal pone la
 * guía en la casilla *i* y enseña su palabra; las demás casillas están ocupadas por la máscara 🟦. Si
 * las palabras estuvieran todas a la vista, la pregunta del final se podría responder de un vistazo a
 * cualquier ritmo, y la escalera no mediría el salto.
 *
 * @property separationFraction la distancia entre los centros de las columnas, como fracción del ancho útil.
 * @property separationDeg esa distancia en grados, si se conoce la geometría.
 */
data class ColumnStimulus(
    val rows: Int,
    val words: List<String>,
    val separationFraction: Double,
    val guideAlpha: Double,
    val separationDeg: Double?,
) : DrillStimulus {
    init {
        require(words.size == 2 * rows) { "dos columnas de $rows son ${2 * rows} palabras, no ${words.size}" }
    }

    override val description: String
        get() = "rows=$rows;separation=${fmt(separationFraction)};guide=${fmt(guideAlpha)};words=" +
            words.joinToString(" ")
}

private fun fmt(value: Double): String = String.format(Locale.ROOT, "%.2f", value)

private fun signed(value: Double): String = String.format(Locale.ROOT, "%+.1f", value)
