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
 * Detecta un PDF sin capa de texto, o con una tan pobre que no sirve (docs/05 §2.1), para que la
 * app lo diga (docs/10 §60). En la fase 2 no hay OCR; qué se deja hacer después con un PDF así lo
 * decide la pantalla de importar.
 *
 * Mira [ScanConfig.samplePages] páginas repartidas por el documento —con 3, las que caen en el 25,
 * el 50 y el 75 %: [pagesToSample]— y lo da por escaneado si **todas** tienen menos de
 * [ScanConfig.minCharsPerPage] caracteres visibles. Si el documento tiene tantas páginas como las que
 * se miran, o menos, se miran todas.
 *
 * No mira las primeras páginas a propósito: la cubierta de un libro es una imagen, la portadilla
 * lleva solo el título, y detrás suele haber una página en blanco o una dedicatoria. Un libro digital
 * normal no llega a 50 caracteres en ninguna de las tres, y mirarlas lo daría por escaneado. En el
 * 25, el 50 y el 75 % ya está el cuerpo, y que tres páginas del cuerpo caigan a la vez en páginas en
 * blanco es muy raro.
 *
 * Por eso se aplica al documento **entero**, justo después de `DocumentExtractor.open` y antes del
 * selector de rangos (docs/05 §5): el caso de uso pide `pagesToSample(info.pageCount)`, extrae solo
 * esas páginas (`extract(pages = …)`) y pasa aquí el documento que resulta, del que se miran todas
 * porque tiene tantas como muestras. Un PDF de 300 páginas se comprueba así en lo que tarda extraer
 * tres. Aplicado a un rango elegido por el usuario, el reparto caería dentro del rango, y un «1-3» de
 * un libro normal —cubierta, portadilla y página en blanco— daría justo el falso positivo que se
 * quiere evitar.
 *
 * Cuenta todas las líneas, sean o no de cuerpo: se usa sobre el documento recién extraído, antes de
 * limpiarlo. Un escaneado que lleva solo una marca de agua o un pie de «Escaneado con…» sigue por
 * debajo del umbral.
 */
object ScannedDetector {
    fun looksScanned(
        doc: DocumentModel,
        config: ScanConfig = ScanConfig(),
    ): ScanVerdict {
        val samples = pagesToSample(doc.pages.size, config).map { i ->
            val page = doc.pages[i]
            PageSample(page.index, visibleChars(page))
        }
        // sin páginas no hay de qué fiarse: no se afirma que esté escaneado
        val scanned = samples.isNotEmpty() && samples.all { it.visibleChars < config.minCharsPerPage }
        return ScanVerdict(scanned, samples)
    }

    /**
     * Las páginas que se miran en un documento de [pageCount] páginas, desde 0 y en orden:
     * `⌊pageCount · k / (samplePages + 1)⌋` para k = 1…[ScanConfig.samplePages], que con más páginas
     * que muestras son distintas y nunca la primera; con menos, todas. Es lo que el caso de uso extrae
     * del original para decidir si está escaneado sin extraerlo entero.
     */
    fun pagesToSample(
        pageCount: Int,
        config: ScanConfig = ScanConfig(),
    ): List<Int> {
        val samples = config.samplePages
        return if (pageCount <= samples) {
            (0 until pageCount).toList()
        } else {
            (1..samples).map { k -> (pageCount.toLong() * k / (samples + 1)).toInt() }
        }
    }

    /** Caracteres que se ven: ni espacios ni caracteres de control. */
    internal fun visibleChars(page: Page): Int =
        page.lines.sumOf { line -> line.text.count { !it.isWhitespace() && !it.isISOControl() } }
}
