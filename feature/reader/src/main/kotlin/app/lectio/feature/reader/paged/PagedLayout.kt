package app.lectio.feature.reader.paged

import androidx.compose.ui.text.TextLayoutResult
import app.lectio.engine.tokenizer.Token

/**
 * Un texto maquetado en páginas: la base del modo 5 (fijaciones guiadas, docs/07 §2.3) y del modo
 * 1 en sus dos variantes (docs/07 §2.4). Los tres presentan **texto real que no se mueve**; lo que
 * cambia entre ellos es qué se dibuja encima: nada, un resalte que avanza por el renglón, o una
 * zona de fijación.
 *
 * Que los tres compartan la misma maquetación no es comodidad, es la condición de docs/07 §2.3: con
 * una fijación por renglón y guía 0, el modo 5 **es** lectura convencional con marcapasos, y eso
 * solo es cierto si los renglones y las páginas son los mismos en los dos.
 *
 * Las páginas cambian sin animación (docs/10 §57b): el desplazamiento continuo mete una variable de
 * control motor que no se quiere medir. Una **columna** son los renglones enteros que caben en
 * [pageHeightPx]; ninguno se parte entre dos. Una página tiene [columns] columnas: una, o dos estrechas
 * en el texto continuo en columnas del modo 1 (docs/10 §119c), la maquetación de periódico, que se leen
 * como en el papel: la de la izquierda de arriba abajo y después la de la derecha. El texto se maqueta
 * una sola vez a la anchura de una columna, y cada columna es un tramo seguido de sus renglones.
 *
 * Lo que el dibujo de la página lee en cada redibujo —qué columnas tiene la página, de `page * columns`
 * a [endSlotOf], y dónde empieza y acaba cada una ([slotTop], [slotBottom])— son enteros o se calcula aquí
 * una vez y se lee de arrays, sin asignar nada (docs/02 §5): en el modo 5 y con el marcapasos la página
 * se redibuja cada vez que el reloj cambia de ítem.
 */
class PagedLayout(
    /** El texto entero, maquetado a la anchura de una columna. */
    val layout: TextLayoutResult,
    val pageHeightPx: Float,
    /** Las columnas de cada página, desde 1. */
    val columns: Int = 1,
) {
    private val firstLineOfSlot: IntArray
    private val slotOfLine: IntArray
    private val slotTops: FloatArray
    private val slotBottoms: FloatArray

    init {
        require(columns >= 1) { "una página tiene al menos una columna" }
        val lines = layout.lineCount
        val slotOf = IntArray(lines)
        val firsts = ArrayList<Int>()
        var slot = -1
        var top = 0f
        for (line in 0 until lines) {
            val bottom = layout.getLineBottom(line)
            // un renglón que no cabe en la columna en curso abre otra; el primero de todos, siempre. El
            // hueco entre dos párrafos no abre ninguna: se queda al final de la anterior, por debajo de
            // la página y sin nada que ver, para que la siguiente empiece con texto. Si no, la columna de
            // la derecha empezaba un renglón más abajo que la de la izquierda, y una página, en blanco
            if (slot < 0 || (bottom - top > pageHeightPx && !layout.isGap(line))) {
                slot++
                firsts += line
                top = layout.getLineTop(line)
            }
            slotOf[line] = slot
        }
        if (firsts.isEmpty()) firsts += 0
        firstLineOfSlot = firsts.toIntArray()
        slotOfLine = slotOf
        val slots = firstLineOfSlot.size
        slotTops = FloatArray(slots) { if (lines == 0) 0f else layout.getLineTop(firstLineOfSlot[it]) }
        slotBottoms = FloatArray(slots) { s ->
            val last = if (s + 1 < slots) firstLineOfSlot[s + 1] - 1 else lines - 1
            if (last < firstLineOfSlot[s]) slotTops[s] else layout.getLineBottom(last)
        }
    }

    /** Cuántas columnas llena el texto, contando todas las páginas. */
    val slotCount: Int get() = firstLineOfSlot.size

    val pageCount: Int get() = (slotCount + columns - 1) / columns

    fun pageOfLine(line: Int): Int = slotOfLine[line] / columns

    /** Las columnas de la página [page], en el orden en que se leen; la última página puede traer menos. */
    fun slotsOf(page: Int): IntRange = page * columns until endSlotOf(page)

    /**
     * La columna que sigue a la última de la página [page]; la primera es `page * columns`. Es [slotsOf]
     * sin el objeto, para el dibujo.
     */
    fun endSlotOf(page: Int): Int = minOf((page + 1) * columns, slotCount)

    /** En qué columna de su página cae [slot], desde 0 a la izquierda. */
    fun columnOf(slot: Int): Int = slot % columns

    /** Dónde empieza la columna [slot] en el texto maquetado: lo que se resta para dibujarla arriba. */
    fun slotTop(slot: Int): Float = slotTops[slot]

    /** Dónde acaba su último renglón: por debajo empieza el primero de la columna siguiente. */
    fun slotBottom(slot: Int): Float = slotBottoms[slot]

    /** Los renglones de la columna [slot]. */
    fun linesOfSlot(slot: Int): IntRange {
        val first = firstLineOfSlot[slot]
        val last = if (slot + 1 < slotCount) firstLineOfSlot[slot + 1] - 1 else layout.lineCount - 1
        return first..last
    }

    /** Dónde empieza la página [page] en el texto maquetado: el comienzo de su primera columna. */
    fun pageTop(page: Int): Float = slotTop(page * columns)

    /** Los renglones de la página [page], los de todas sus columnas, en el orden en que se leen. */
    fun linesOf(page: Int): IntRange {
        val slots = slotsOf(page)
        return linesOfSlot(slots.first).first..linesOfSlot(slots.last).last
    }

    /**
     * Los tokens de cada renglón, en orden: los que **empiezan** en él. La maquetación no pone guiones
     * de corte, pero sí puede partir una palabra —tras el guion de un compuesto, o una más ancha que la
     * columna—, y entonces el token es del renglón donde empieza; quien dibuje su zona la corta en el
     * borde de ese renglón. Los saltos de párrafo no caen en ninguno: son los huecos entre renglones.
     */
    fun tokenLines(tokens: List<Token>): List<IntRange> {
        val ranges = ArrayList<IntRange>(layout.lineCount)
        var line = -1
        var start = -1
        var end = -1
        for (t in tokens.indices) {
            if (tokens[t].kind == Token.Kind.PARAGRAPH_BREAK) continue
            val l = layout.getLineForOffset(tokens[t].start)
            if (l != line) {
                if (line >= 0) ranges += start..end
                line = l
                start = t
            }
            end = t
        }
        if (line >= 0) ranges += start..end
        return ranges
    }
}

/** Un renglón sin nada que ver: el hueco que deja un salto de párrafo. */
private fun TextLayoutResult.isGap(line: Int): Boolean = getLineEnd(line, visibleEnd = true) <= getLineStart(line)
