package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine

/**
 * El primer limpiador de la cadena (docs/05 §3.1): pasa [CharacterNormalizer] por cada trozo de
 * cada línea, en todas las páginas y con cualquier papel. No depende de la geometría, así que
 * también actúa sobre el TXT y el Markdown.
 *
 * Trabaja trozo a trozo y no sobre el texto de la línea para no perder las medidas ni la fuente de
 * cada trozo, que usan los limpiadores siguientes, y deja la línea entera como la dejaría
 * [CharacterNormalizer] sobre su texto. Para eso, el guion blando del final solo se conserva en el
 * trozo que acaba la línea (el último con contenido, porque detrás puede quedar un trozo de solo
 * espacios), y una tilde combinante que abre un trozo pasa al anterior para componerse con su letra.
 *
 * No devuelve [app.lectio.engine.ingest.ChangedSpan]: son cambios triviales y muchos (un PDF de
 * LaTeX tiene una ligadura cada pocas líneas), y la revisión no tiene nada que confirmar en ellos.
 * [CleanResult.affected] cuenta las líneas cuyo texto cambió.
 */
class NormalizeCleaner : TextCleaner {
    override val id: String = CleanerIds.NORMALIZE

    override fun clean(doc: DocumentModel): CleanResult {
        var changedLines = 0
        val cleaned = doc.mapPages { page ->
            page.copy(
                lines = page.lines.map { line ->
                    // cuenta el texto, no los trozos: pasar una tilde de un trozo a otro no cambia la línea
                    normalizeLine(line).also { if (it !== line && it.text != line.text) changedLines++ }
                },
            )
        }
        return CleanResult(cleaned, affected = changedLines)
    }

    /** La línea normalizada, o la misma instancia si no cambia nada. */
    private fun normalizeLine(line: TextLine): TextLine {
        val texts = attachLeadingMarks(line.runs.map { it.text })
        val lastContent = texts.indexOfLast { text -> !text.all(CharacterNormalizer::isFiller) }
        var changed = false
        val runs = line.runs.mapIndexed { i, run ->
            val text = CharacterNormalizer.normalize(texts[i], endsLine = i >= lastContent)
            if (text == run.text) {
                run
            } else {
                changed = true
                run.copy(text = text)
            }
        }
        return if (changed) line.copy(runs = runs) else line
    }

    /**
     * Una tilde combinante al principio de un trozo es de la última letra del anterior: el
     * extractor cortó entre las dos porque cambiaba la fuente. Se pasa, con los invisibles que la
     * acompañen, al trozo anterior que tenga texto, para que NFC pueda componer la pareja; si no,
     * quedarían `n` y la tilde sueltas en dos trozos y la línea no estaría en NFC.
     */
    private fun attachLeadingMarks(texts: List<String>): List<String> {
        val out = texts.toMutableList()
        for (i in 1 until out.size) {
            val prefix = out[i].takeWhile(::clingsToPrevious)
            val target = (i - 1 downTo 0).firstOrNull { out[it].isNotEmpty() }
            if (prefix.isNotEmpty() && target != null) {
                out[target] += prefix
                out[i] = out[i].substring(prefix.length)
            }
        }
        return out
    }

    /**
     * Tildes combinantes y lo que la normalización va a quitar: los caracteres de formato (el
     * guion blando incluido) y los de control que no son un salto ni un tabulador, que separan.
     */
    private fun clingsToPrevious(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK,
        Character.FORMAT,
        -> true
        Character.CONTROL -> !c.isWhitespace() && c != NEXT_LINE
        else -> false
    }

    private companion object {
        const val NEXT_LINE = '\u0085'
    }
}
