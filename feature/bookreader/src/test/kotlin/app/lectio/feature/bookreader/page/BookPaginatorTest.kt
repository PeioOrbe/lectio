package app.lectio.feature.bookreader.page

import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.domain.BodyWordMap
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.bookreader.BookSamples
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las páginas de un libro de verdad (G602 y el ajuste 13), medidas con la maquetación de Android: con
 * Robolectric y los gráficos nativos, en la pantalla de las capturas. Los libros son prosa española sorteada
 * con semilla y con todo lo que la página rica pinta ([ComfortBooks]).
 *
 * Lo que se prueba es lo que el lector cómodo da por hecho: que las páginas de un capítulo lo cubren entero,
 * en orden, sin huecos y sin repetir un renglón; que pasar página cruza de capítulo en los dos sentidos; que
 * con la letra más grande salen más páginas y el mismo sitio sigue en su página; que aterrizar lejos da una
 * página provisional y después la de verdad con la misma palabra; que el número de páginas de un capítulo
 * sale cuando está cortado entero; que el idioma, los guiones y la alineación llegan a la maqueta; que el
 * tema no cambia ni una frontera; que pasar página a una vecina ya montada no mide nada, tampoco en una
 * provisional; que cada página se encuentra por su primera palabra, aunque empiece a mitad de ella; y que
 * cerrar la fuente para lo de fondo.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookPaginatorTest {
    private val scope = CoroutineScope(SupervisorJob())
    private val factory = PaginatorFactory(RuntimeEnvironment.getApplication())

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun lasPaginasCubrenCadaCapituloEnOrdenSinHuecosYCadaRenglonUnaVez(): Unit = runBlocking {
        SEEDS.forEach { seed ->
            val input = ComfortBooks.book(seed, words = listOf(700, 1_200, 400))
            val source = source(input)
            val pages = walk(source)
            withClue("semilla $seed") { checkCoverage(input, source.geometry, pages) }
            source.close()
        }
    }

    @Test
    fun unTextoSinCapitulosEsUnSoloCapituloCubiertoEntero(): Unit = runBlocking {
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(600, 600), chapters = false)
        val source = source(input)
        val pages = walk(source)
        pages.map { it.section.chapter }.distinct() shouldBe listOf(0)
        checkCoverage(input, source.geometry, pages)
    }

    @Test
    fun conLaLetraMayorSalenMasPaginasYCadaSitioSigueEnSuPagina(): Unit = runBlocking {
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(1_500, 900))
        val small = source(input, ComfortBooks.phone(ComfortPreferences(fontSizeSp = 19f)))
        val big = source(input, ComfortBooks.phone(ComfortPreferences(fontSizeSp = 26f)))
        val anchors = input.chapters.flatMap { chapter ->
            FRACTIONS.map { ComfortBooks.wordAt(input.body, chapter.bodyStart, chapter.bodyEnd, it) }
        }
        for (anchor in anchors) {
            for (source in listOf(small, big)) {
                val page = source.pageAt(anchor)
                withClue("offset $anchor en la página ${page.index} [${page.startOffset}, ${page.endOffset})") {
                    page.provisional shouldBe false
                    (page.startOffset <= anchor && anchor < page.endOffset) shouldBe true
                }
            }
        }
        val smallCounts = withTimeout(TIMEOUT_MS) { small.chapterPageCounts.first { it.size == 2 } }
        val bigCounts = withTimeout(TIMEOUT_MS) { big.chapterPageCounts.first { it.size == 2 } }
        bigCounts.values.sum() shouldBeGreaterThan smallCounts.values.sum()
        input.chapters.forEach { chapter -> bigCounts.getValue(chapter.index) shouldBeGreaterThan 0 }
    }

    @Test
    fun aterrizarLejosDaUnaProvisionalYDespuesLaDeVerdadConLaMismaPalabra(): Unit = runBlocking {
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(20_000), chapters = false, rich = false)
        val source = source(input)
        val anchor = ComfortBooks.paragraphs(input.body).first { it.start > input.body.length * 9 / 10 }.start

        val provisional = source.pageAt(anchor)
        provisional.provisional shouldBe true
        provisional.index.shouldBeNull()
        provisional.startOffset shouldBe anchor
        (anchor < provisional.endOffset) shouldBe true

        // hacia delante sigue desde donde acaba, sea en su corrida o ya en las de verdad
        val after = source.next(provisional).shouldNotBeNull()
        (after.startOffset <= provisional.endOffset && provisional.endOffset < after.endOffset) shouldBe true

        withTimeout(TIMEOUT_MS) { source.paginatedUpTo.first { (it[0] ?: 0) > provisional.startOffset } }
        val real = source.pageAt(anchor)
        real.provisional shouldBe false
        real.index.shouldNotBeNull()
        (real.startOffset <= anchor && anchor < real.endOffset) shouldBe true

        // y hacia atrás de la primera provisional, la de verdad que lleva lo de antes
        val before = source.previous(provisional).shouldNotBeNull()
        before.provisional shouldBe false
        (before.startOffset <= anchor - 1 && anchor - 1 < before.endOffset) shouldBe true
    }

    /**
     * S1: cada página con palabras se encuentra por su primera palabra, también la que empieza a mitad de ella
     * —tras un guion de corte («nom-» / «bre»), que Robolectric pone, o el de un compuesto—: [BodyWordMap.wordAt]
     * le da la palabra partida a la página que empieza dentro, y buscarla por su primer carácter daría la anterior.
     */
    @Test
    fun cadaPaginaSeAterrizaPorSuPrimeraPalabraTambienSiEmpiezaAMitadDeElla(): Unit = runBlocking {
        var split = 0
        for (input in BookSamples.all() + ComfortBooks.book(SEEDS.first(), words = listOf(1_500, 900))) {
            val words = wordMapOf(input)
            for (comfort in SPLIT_COMFORTS) {
                val source = source(input, ComfortBooks.phone(comfort))
                for (page in walk(source)) {
                    val first = words.wordAt(page.startOffset)
                    if (first >= words.wordAt(page.endOffset)) continue // una página sin palabras
                    if (words.startOffsetOf(first) < page.startOffset) split++
                    val landed = source.pageAt(words.landingOffsetOf(first))
                    withClue("[${page.startOffset}, ${page.endOffset}) a ${comfort.fontSizeSp} sp") {
                        (landed.startOffset to landed.endOffset) shouldBe (page.startOffset to page.endOffset)
                        landed.index shouldBe page.index
                    }
                }
                source.close()
            }
        }
        println("[S1] páginas que empiezan a mitad de su primera palabra: $split")
        withClue("ninguna página empezó a mitad de una palabra: el caso no se ha probado") {
            split shouldBeGreaterThan 0
        }
    }

    @Test
    fun pasarPaginaCruzaDeCapituloEnLosDosSentidosYParaEnLosExtremos(): Unit = runBlocking {
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(500, 600, 450))
        val source = source(input)
        val second = input.chapters[1]

        val opening = source.pageAt(second.bodyStart)
        opening.section.chapter shouldBe 1
        opening.index shouldBe 0

        val closing = source.previous(opening).shouldNotBeNull()
        closing.section.chapter shouldBe 0
        closing.endOffset shouldBe second.bodyStart
        closing.index shouldBe source.chapterPageCounts.value.getValue(0) - 1

        val again = source.next(closing).shouldNotBeNull()
        again.section.chapter shouldBe 1
        again.index shouldBe 0
        again.startOffset shouldBe opening.startOffset

        source.previous(source.pageAt(0)).shouldBeNull()
        val last = source.pageAt(input.body.length)
        last.endOffset shouldBe input.body.length
        source.next(last).shouldBeNull()
    }

    @Test
    fun elNumeroDePaginasDeUnCapituloSaleCuandoEstaCortadoEntero(): Unit = runBlocking {
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(400, 800, 300, 500))
        val source = source(input)
        source.chapterPageCounts.value shouldBe emptyMap()
        source.paginatedUpTo.value shouldBe emptyMap()

        val pages = walk(source)
        val counted = pages.groupingBy { it.section.chapter }.eachCount()
        withTimeout(TIMEOUT_MS) { source.chapterPageCounts.first { it.size == input.chapters.size } } shouldBe counted
        source.paginatedUpTo.value shouldBe input.chapters.associate { it.index to it.bodyEnd }
    }

    @Test
    fun elIdiomaLosGuionesYLaAlineacionLleganALaMaqueta(): Unit = runBlocking {
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(400), rich = false)
        val anchor = ComfortBooks.paragraphs(input.body)[1].start

        val style = paragraphStyleAt(source(input), anchor)
        style.localeList?.map { it.toLanguageTag() } shouldBe listOf("es")
        style.hyphens shouldBe Hyphens.Auto
        style.textAlign shouldBe TextAlign.Justify
        style.lineBreak shouldBe LineBreak.Paragraph

        val english = input.copy(language = "en")
        val plain = ComfortPreferences(justified = false, hyphenated = false)
        val other = paragraphStyleAt(source(english, ComfortBooks.phone(plain)), anchor)
        other.localeList?.map { it.toLanguageTag() } shouldBe listOf("en")
        other.hyphens shouldBe Hyphens.None
        other.textAlign shouldBe TextAlign.Start
    }

    @Test
    fun elTemaNoPideOtraFuenteNiMueveUnaFrontera(): Unit = runBlocking {
        val spec = ComfortBooks.phone()
        val comfort = spec.comfort
        spec.paginatesLike(
            spec.copy(comfort = comfort.copy(theme = ReaderTheme.DARK, pageAnimation = false, volumeKeys = true)),
        ) shouldBe true
        listOf(
            comfort.copy(fontSizeSp = 20f),
            comfort.copy(lineHeightEm = 1.8f),
            comfort.copy(margins = ComfortMargins.WIDE),
            comfort.copy(justified = false),
            comfort.copy(hyphenated = false),
            comfort.copy(font = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT),
        ).forEach { changed -> withClue(changed) { spec.paginatesLike(spec.copy(comfort = changed)) shouldBe false } }
        spec.paginatesLike(spec.copy(widthPx = spec.widthPx - 1)) shouldBe false
        spec.paginatesLike(spec.copy(cutoutTopPx = 40)) shouldBe false

        val input = ComfortBooks.book(SEEDS.first(), words = listOf(600, 400))
        val sepia = walk(source(input, spec)).map { it.startOffset to it.endOffset }
        val dark = walk(source(input, spec.copy(comfort = comfort.copy(theme = ReaderTheme.DARK))))
        dark.map { it.startOffset to it.endOffset } shouldBe sepia
    }

    @Test
    fun pasarPaginaAUnaVecinaYaMontadaNoMideNada(): Unit = runBlocking {
        // un capítulo largo, aterrizando pronto: lo de fondo mide después muchos más bloques de los que guarda
        // su caché, así que lo único que puede dejar la vecina sin medir es haberla montado por adelantado
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(6_000, 800))
        val source = source(input)
        val first = input.chapters.first()
        val page = source.pageAt(ComfortBooks.wordAt(input.body, first.bodyStart, first.bodyEnd, EARLY))
        withTimeout(TIMEOUT_MS) { source.idle.first { it } }

        val next = source.next(page).shouldNotBeNull()
        source.measuredByLastRequest shouldBe 0
        next.startOffset shouldBe page.endOffset

        withTimeout(TIMEOUT_MS) { source.idle.first { it } }
        val back = source.previous(next).shouldNotBeNull()
        source.measuredByLastRequest shouldBe 0
        back shouldBe page
    }

    @Test
    fun pasarPaginaEnUnaProvisionalTampocoMideNada(): Unit = runBlocking {
        // un texto sin capítulos aterrizando lejos: la página es provisional, y la de verdad tarda en llegar
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(20_000), chapters = false, rich = false)
        val source = source(input)
        val anchor = ComfortBooks.paragraphs(input.body).first { it.start > input.body.length * 9 / 10 }.start
        var page = source.pageAt(anchor)
        page.provisional shouldBe true

        // varias vueltas: la primera página de la corrida puede traer ya cortada su siguiente, pero no todas
        repeat(TURNS) { turn ->
            val shown = page
            // se espera a que lo de fondo monte la siguiente, no a que todo esté cortado: entonces la siguiente
            // ya sería de verdad; y si la de verdad llega antes, se sale para que el test lo diga
            withTimeout(TIMEOUT_MS) {
                combine(source.laidOutSinceRequest, source.paginatedUpTo) { ahead, upTo ->
                    ahead > 0 || (upTo[0] ?: 0) > shown.endOffset
                }.first { it }
            }
            withClue("vuelta $turn: lo de fondo montó la siguiente antes de que llegara la de verdad") {
                source.laidOutSinceRequest.value shouldBeGreaterThan 0
            }
            page = source.next(shown).shouldNotBeNull()
            withClue("vuelta $turn") {
                page.provisional shouldBe true
                page.startOffset shouldBe shown.endOffset
                source.measuredByLastRequest shouldBe 0
            }
        }
    }

    @Test
    fun cerrarLaFuenteConLoDeFondoTrabajandoLoParaYNadaCambiaDespues(): Unit = runBlocking {
        // dos capítulos largos: al cerrar, lo de fondo está a mitad de cortarlos
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(20_000, 20_000))
        val source = source(input)
        val page = source.pageAt(0)
        withClue("lo de fondo trabaja al cerrar") { source.idle.value shouldBe false }

        source.close()
        source.background.isCancelled shouldBe true
        withTimeout(TIMEOUT_MS) { source.background.join() }
        val upTo = source.paginatedUpTo.value
        val counts = source.chapterPageCounts.value
        withClue("no llegó a cortar los dos capítulos") { (counts.size < input.chapters.size) shouldBe true }
        // cada página pedida pasa por el hilo del paginador: si lo de fondo siguiera vivo, cortaría entre una y otra
        repeat(TURNS) { source.pageAt(page.startOffset) }
        source.paginatedUpTo.value shouldBe upTo
        source.chapterPageCounts.value shouldBe counts
    }

    @Test
    fun unaFuenteCerradaNoTrabajaDeFondoPeroSigueRespondiendo(): Unit = runBlocking {
        val input = ComfortBooks.book(SEEDS.first(), words = listOf(800, 800))
        val source = source(input)
        source.close()

        val page = source.pageAt(0)
        source.idle.value shouldBe true
        // solo se cortó hasta la página pedida: nadie siguió con el capítulo ni con el siguiente
        source.chapterPageCounts.value shouldBe emptyMap()
        (source.paginatedUpTo.value.getValue(0) < input.chapters.first().bodyEnd) shouldBe true
        source.next(page).shouldNotBeNull().startOffset shouldBe page.endOffset
    }

    private fun source(
        input: BookLayoutInput,
        spec: LayoutSpec = ComfortBooks.phone(),
    ): BookPaginator = factory.create(input, spec, scope) as BookPaginator

    private suspend fun paragraphStyleAt(
        source: PageSource,
        anchor: Int,
    ) = source.pageAt(anchor).slices.first { it.decoration == null && it.offsets.toBody(1) == it.offsets.toBody(0) + 1 }
        .layout.shouldNotBeNull()
        .layoutInput.style

    private companion object {
        val SEEDS = listOf(20_261_017L, 7L, 1_984L)

        /** Dónde se aterriza en cada capítulo, en fracción de su largo. */
        val FRACTIONS = listOf(0.0, 0.13, 0.5, 0.77, 0.99)

        const val EARLY = 0.2

        const val TIMEOUT_MS = 120_000L

        /** Cuántas veces se pasa página, o se pide otra, en los casos de lo de fondo. */
        const val TURNS = 8

        /** Tamaños con que se buscan páginas que empiezan a mitad de palabra: cuanto mayor, más guiones. */
        val SPLIT_COMFORTS = listOf(19f, 26f, 32f).map { ComfortPreferences(fontSizeSp = it) }

        /**
         * Las palabras del libro como las cuenta la app ([BodyWordMap]), con trozos que tienen las palabras del
         * tokenizador sobre su texto recortado, que es como las numera el mapa.
         */
        fun wordMapOf(input: BookLayoutInput): BodyWordMap {
            val tokenizer = Tokenizer(SpanishProfile())
            val starts = input.chunks.map { it.bodyStart }.sorted()
            val chunks = starts.mapIndexed { i, start ->
                val end = starts.getOrNull(i + 1) ?: input.body.length
                val words = tokenizer.tokenize(input.body.substring(start, end).trim()).count { it.isWord }
                TextSegmentRecord(
                    id = "k$i",
                    textId = "t",
                    kind = SegmentKind.CHUNK,
                    label = "",
                    orderIndex = i,
                    charStart = start,
                    charEnd = end,
                    contentHash = "",
                    wordCount = words,
                    syllableCount = 0,
                    difficultyScore = 0.0,
                    genreOverride = null,
                    hasQuestionSet = false,
                )
            }
            return BodyWordMap(input.body, chunks, SpanishProfile())
        }

        /** Lo que se perdona al sumar alturas en coma flotante. */
        const val FIT_TOLERANCE = 0.5f

        /** Todas las páginas del libro, de la primera a la última, pasando página. */
        suspend fun walk(source: PageSource): List<LaidOutPage> {
            val pages = mutableListOf(source.pageAt(0))
            while (pages.size < MAX_PAGES) {
                pages += source.next(pages.last()) ?: return pages
            }
            error("más de $MAX_PAGES páginas: pasar página no se acaba")
        }

        const val MAX_PAGES = 2_000

        /**
         * Lo que tiene que cumplir el recorrido entero de un libro: páginas de verdad, numeradas desde 0 en
         * cada capítulo, seguidas y hasta el final del capítulo; la primera empieza en su primer párrafo; los
         * renglones de los párrafos, en el orden de las páginas, son exactamente los párrafos del cuerpo; cada
         * renglón cae en su página; y lo de una página cabe en ella, salvo un renglón más alto que la página.
         */
        fun checkCoverage(
            input: BookLayoutInput,
            geometry: ComfortGeometry,
            pages: List<LaidOutPage>,
        ) {
            val chapters = input.chapters.ifEmpty { listOf(ChapterRange(0, null, "", 0, input.body.length)) }
            pages.filter { it.provisional }.shouldBeEmpty()
            val byChapter = pages.groupBy { it.section.chapter }
            byChapter.keys.toList() shouldBe chapters.map { it.index }
            for (chapter in chapters) {
                val own = byChapter.getValue(chapter.index)
                withClue("capítulo ${chapter.index}") {
                    own.map { it.index } shouldBe own.indices.toList()
                    own.zipWithNext().forEach { (a, b) -> a.endOffset shouldBe b.startOffset }
                    own.last().endOffset shouldBe chapter.bodyEnd
                    val paragraphs = ComfortBooks.paragraphs(input.body, chapter.bodyStart, chapter.bodyEnd)
                    own.first().startOffset shouldBe paragraphs.first().start
                    own.forEach { page -> checkPage(input.body, geometry, page) }
                    tile(own.flatMap { paragraphLines(input.body, it) }) shouldBe paragraphs
                }
            }
        }

        private fun checkPage(
            body: String,
            geometry: ComfortGeometry,
            page: LaidOutPage,
        ) {
            val lines = page.slices.sumOf { it.lastLine - it.firstLine + 1 }
            withClue("página ${page.index} [${page.startOffset}, ${page.endOffset}) con $lines renglones") {
                for (line in paragraphLines(body, page)) {
                    (line.start >= page.startOffset && line.start < page.endOffset) shouldBe true
                }
                // las coordenadas son de la pantalla: dentro de los márgenes y de la columna
                for (slice in page.slices) {
                    val layout = slice.layout.shouldNotBeNull()
                    (slice.top >= geometry.topPx - FIT_TOLERANCE) shouldBe true
                    (slice.left >= geometry.leftPx - FIT_TOLERANCE) shouldBe true
                    val right = slice.left + layout.size.width
                    (right <= geometry.leftPx + geometry.columnPx + FIT_TOLERANCE) shouldBe true
                }
                if (lines > 1) {
                    for (slice in page.slices) {
                        val layout = slice.layout.shouldNotBeNull()
                        val bottom = slice.top - geometry.topPx +
                            layout.getLineBottom(slice.lastLine) - layout.getLineTop(slice.firstLine)
                        (bottom <= geometry.pageHeightPx + FIT_TOLERANCE) shouldBe true
                    }
                }
            }
        }

        /** Los renglones de los párrafos de [page], en orden, como tramos del cuerpo. */
        fun paragraphLines(
            body: String,
            page: LaidOutPage,
        ): List<ComfortBooks.Para> = page.slices.flatMap { slice ->
            val layout = slice.layout
            val text = layout?.layoutInput?.text?.text.orEmpty()
            val start = slice.offsets.toBody(0)
            // un párrafo es la subcadena exacta del cuerpo; un título o una escena tienen todo en su sitio
            val exact = slice.offsets.toBody(text.length) == start + text.length && body.startsWith(text, start)
            val isParagraph = slice.decoration == null && text.isNotEmpty() && exact
            if (layout == null || !isParagraph) {
                emptyList()
            } else {
                (slice.firstLine..slice.lastLine).map { line ->
                    ComfortBooks.Para(
                        slice.offsets.toBody(layout.getLineStart(line)),
                        slice.offsets.toBody(layout.getLineEnd(line)),
                    )
                }
            }
        }

        /** Junta los renglones seguidos —cada uno empieza donde acaba el anterior— en los tramos que cubren. */
        fun tile(lines: List<ComfortBooks.Para>): List<ComfortBooks.Para> {
            val tiles = ArrayList<ComfortBooks.Para>()
            for (line in lines) {
                val last = tiles.lastOrNull()
                if (last != null && last.end == line.start) {
                    tiles[tiles.lastIndex] = ComfortBooks.Para(last.start, line.end)
                } else {
                    tiles += line
                }
            }
            return tiles
        }
    }
}

/** El móvil de las capturas (G618): 411 × 891 dp a 420 dpi. */
internal const val PHONE_QUALIFIERS = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav"
