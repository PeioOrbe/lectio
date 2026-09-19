package app.lectio.engine.ingest

/**
 * Cuándo un PDF parece escaneado (docs/05 §2.1): menos de [minCharsPerPage] caracteres visibles en
 * cada una de [samplePages] páginas.
 */
data class ScanConfig(
    val minCharsPerPage: Int = DEFAULT_MIN_CHARS_PER_PAGE,
    val samplePages: Int = DEFAULT_SAMPLE_PAGES,
) {
    init {
        require(minCharsPerPage >= 1) { "minCharsPerPage tiene que ser positivo: $minCharsPerPage" }
        require(samplePages >= 1) { "hay que mirar al menos una página: samplePages = $samplePages" }
    }

    companion object {
        const val DEFAULT_MIN_CHARS_PER_PAGE = 50
        const val DEFAULT_SAMPLE_PAGES = 3
    }
}

/** Una página mirada: su [Page.index] en el original y sus caracteres visibles. */
data class PageSample(
    val pageIndex: Int,
    val visibleChars: Int,
)

/** El veredicto y las páginas en que se basa, que la pantalla puede enseñar. */
data class ScanVerdict(
    val scanned: Boolean,
    val samples: List<PageSample>,
)

/**
 * Detecta un PDF sin capa de texto, o con una tan pobre que no sirve (docs/05 §2.1). La app lo dice
 * y no lo importa: en la fase 2 no hay OCR (docs/10 §60).
 *
 * Mira [ScanConfig.samplePages] páginas repartidas por el documento —con 3, las que caen en el 25,
 * el 50 y el 75 %— y lo da por escaneado si **todas** tienen menos de [ScanConfig.minCharsPerPage]
 * caracteres visibles. Si el documento tiene tantas páginas como las que se miran, o menos, se miran
 * todas.
 *
 * No mira las primeras páginas a propósito: la cubierta de un libro es una imagen, la portadilla
 * lleva solo el título, y detrás suele haber una página en blanco o una dedicatoria. Un libro digital
 * normal no llega a 50 caracteres en ninguna de las tres, y mirarlas lo daría por escaneado. En el
 * 25, el 50 y el 75 % ya está el cuerpo, y que tres páginas del cuerpo caigan a la vez en páginas en
 * blanco es muy raro.
 *
 * Cuenta todas las líneas, sean o no de cuerpo: se usa sobre el documento recién extraído, antes de
 * limpiarlo. Un escaneado que lleva solo una marca de agua o un pie de «Escaneado con…» sigue por
 * debajo del umbral. Con un rango de páginas, se reparte sobre las páginas extraídas.
 */
object ScannedDetector {
    fun looksScanned(
        doc: DocumentModel,
        config: ScanConfig = ScanConfig(),
    ): ScanVerdict {
        val samples = samplePositions(doc.pages.size, config.samplePages).map { i ->
            val page = doc.pages[i]
            PageSample(page.index, visibleChars(page))
        }
        // sin páginas no hay de qué fiarse: no se afirma que esté escaneado
        val scanned = samples.isNotEmpty() && samples.all { it.visibleChars < config.minCharsPerPage }
        return ScanVerdict(scanned, samples)
    }

    /**
     * Las posiciones que se miran en una lista de [pageCount] páginas: `⌊pageCount · k / (samples + 1)⌋`
     * para k = 1…[samples], que con más páginas que muestras son distintas y nunca la primera; con
     * menos, todas.
     */
    internal fun samplePositions(
        pageCount: Int,
        samples: Int,
    ): List<Int> = if (pageCount <= samples) {
        (0 until pageCount).toList()
    } else {
        (1..samples).map { k -> (pageCount.toLong() * k / (samples + 1)).toInt() }
    }

    /** Caracteres que se ven: ni espacios ni caracteres de control. */
    internal fun visibleChars(page: Page): Int =
        page.lines.sumOf { line -> line.text.count { !it.isWhitespace() && !it.isISOControl() } }
}
