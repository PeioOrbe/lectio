package app.lectio.feature.importer

import app.lectio.engine.ingest.PageRangeError
import app.lectio.engine.ingest.PageRangeResult
import app.lectio.engine.ingest.PageRanges

/**
 * Las reglas del selector de páginas (docs/05 §5), sin interfaz: el campo y las miniaturas son dos
 * vistas de una misma selección. Lo escrito se valida con [PageRanges.parse]; tocar una miniatura
 * marca o desmarca esa página sobre lo que se ve y reescribe el campo con [PageRanges.format], así
 * que lo escrito y lo marcado nunca se contradicen.
 */
internal object PageSelection {
    fun whole(state: PageSelectionUi): PageSelectionUi = state.copy(wholeDocument = true, error = null)

    /** Páginas concretas: con lo que haya escrito; sin nada escrito aún no hay error que enseñar. */
    fun specific(state: PageSelectionUi): PageSelectionUi = if (state.rangeText.isBlank()) {
        state.copy(wholeDocument = false, selected = emptySet(), error = null)
    } else {
        typed(state, state.rangeText)
    }

    fun typed(
        state: PageSelectionUi,
        text: String,
    ): PageSelectionUi = when (val result = PageRanges.parse(text, state.pageCount)) {
        is PageRangeResult.Valid -> state.copy(
            wholeDocument = false,
            rangeText = text,
            selected = result.pages,
            error = null,
        )
        // las miniaturas siguen enseñando lo último que valía
        is PageRangeResult.Invalid -> state.copy(wholeDocument = false, rangeText = text, error = result.error.toUi())
    }

    /**
     * Marca o desmarca [page] (desde 0) sobre lo que se ve: con el documento entero, quitar una
     * página deja todas las demás. Desmarcar la última deja el campo vacío, con su error.
     */
    fun toggled(
        state: PageSelectionUi,
        page: Int,
    ): PageSelectionUi {
        if (page !in 0 until state.pageCount) return state
        val shown = if (state.wholeDocument) (0 until state.pageCount).toSet() else state.selected
        val next = if (page in shown) shown - page else shown + page
        return state.copy(
            wholeDocument = false,
            rangeText = PageRanges.format(next),
            selected = next,
            error = if (next.isEmpty()) RangeError.Empty else null,
        )
    }

    /** Lo que se pide al extractor: null = todas. */
    fun pagesToExtract(state: PageSelectionUi): Set<Int>? = if (state.wholeDocument) null else state.selected

    private fun PageRangeError.toUi(): RangeError = when (this) {
        PageRangeError.Empty -> RangeError.Empty
        is PageRangeError.Syntax -> RangeError.Syntax(item)
        is PageRangeError.Reversed -> RangeError.Reversed(item, from, to)
        is PageRangeError.OutOfRange -> RangeError.OutOfRange(item, page, pageCount)
    }
}
