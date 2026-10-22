package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.TextLine

/**
 * [doc] sin las líneas que [drops] señala por la posición de su página en [DocumentModel.pages] y su
 * índice en ella. [drops] se llama una vez por línea, en el orden del documento, así que quien quita
 * puede apuntar ahí lo quitado.
 *
 * Una línea quitada **no se lleva su cambio de escena** (fase 11, [TextLine.sceneBreakBefore]): la marca
 * pasa a la siguiente línea que se queda, en la misma página o en las siguientes, que es donde vuelve a
 * empezar lo que se lee. Un encabezado o un número de página entre dos escenas no son el hueco entre ellas.
 * Una marca en lo último del documento no tiene adónde ir y se pierde, como en la composición.
 *
 * Las páginas donde no se quita nada se quedan como estaban (la misma instancia), y si no se quita nada,
 * el documento.
 */
internal fun withoutLines(
    doc: DocumentModel,
    drops: (page: Int, line: Int) -> Boolean,
): DocumentModel {
    var carried = false
    var changed = false
    val pages = doc.pages.mapIndexed { p, page ->
        val kept = ArrayList<TextLine>(page.lines.size)
        var pageChanged = false
        page.lines.forEachIndexed { i, line ->
            when {
                drops(p, i) -> {
                    carried = carried || line.sceneBreakBefore
                    pageChanged = true
                }
                carried && !line.sceneBreakBefore -> {
                    kept += line.copy(sceneBreakBefore = true)
                    carried = false
                    pageChanged = true
                }
                else -> {
                    kept += line
                    carried = false
                }
            }
        }
        changed = changed || pageChanged
        if (pageChanged) page.copy(lines = kept) else page
    }
    return if (changed) doc.copy(pages = pages) else doc
}
