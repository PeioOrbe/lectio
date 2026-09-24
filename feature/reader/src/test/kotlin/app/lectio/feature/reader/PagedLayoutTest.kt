package app.lectio.feature.reader

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.reader.paged.PageGeometry
import app.lectio.feature.reader.paged.PagedLayout
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import java.lang.management.ManagementFactory
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La página en columnas (`PagedLayout`, docs/10 §119c): el texto continuo en dos columnas estrechas se
 * lee como en el papel —la izquierda de arriba abajo y después la derecha— y con una columna todo sigue
 * como en los modos 1 y 5 de la fase 4. Con Robolectric porque una página necesita la maquetación de
 * verdad, en la pantalla de las capturas (411 × 891 dp).
 *
 * Cada caso corre sobre [TEXTS]: el mismo cuerpo detrás de una entrada de largo creciente, para que los
 * cortes de columna caigan cada vez en otro renglón, y alguno en el hueco entre dos párrafos.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagedLayoutTest {
    @Test
    fun dosColumnasSeLeenLaIzquierdaYDespuesLaDerechaSinPerderNiRepetirRenglones() {
        TEXTS.forEachIndexed { t, text ->
            val (geometry, paged) = laidOut(text, columns = 2)
            withClue("texto $t") {
                paged.pageCount shouldBeGreaterThan 1
                paged.pageCount shouldBe (paged.slotCount + 1) / 2
                (0 until paged.pageCount).forEach { page ->
                    val slots = paged.slotsOf(page)
                    slots.first shouldBe 2 * page
                    slots.map(paged::columnOf) shouldContainExactly listOf(0, 1).take(slots.count())
                    paged.linesOf(page).forEach { paged.pageOfLine(it) shouldBe page }
                }
                // los renglones de las columnas, en orden, son todos los del texto, una vez cada uno
                (0 until paged.slotCount).flatMap { paged.linesOfSlot(it).toList() } shouldContainExactly
                    (0 until paged.layout.lineCount).toList()
                textFits(paged, geometry)
            }
        }
    }

    @Test
    fun dosColumnasEstrechasOcupanLaMedidaDeUna() {
        val (two, _) = laidOut(TEXTS.first(), columns = 2)
        val (one, _) = laidOut(TEXTS.first(), columns = 1)
        two.leftOf(0) shouldBe one.columnLeft
        two.leftOf(1) shouldBe (two.leftOf(0) + two.columnWidth + two.gutter)
        (two.leftOf(1) + two.columnWidth) shouldBe ((one.columnLeft + one.columnWidth) plusOrMinus 0.5f)
        one.gutter shouldBe 0f
    }

    /**
     * El hueco de un párrafo no abre una columna ni una página: si lo hiciera, la columna de la derecha
     * empezaría un renglón más abajo que la de la izquierda.
     */
    @Test
    fun ningunaColumnaNiPaginaEmpiezaConElHuecoDeUnParrafo() {
        TEXTS.forEachIndexed { t, text ->
            listOf(1, 2).forEach { columns ->
                val (_, paged) = laidOut(text, columns)
                withClue("texto $t en $columns columnas") {
                    (0 until paged.layout.lineCount).count { paged.blank(it) } shouldBe PARAGRAPHS
                    (0 until paged.slotCount).forEach { slot ->
                        withClue("columna $slot") { paged.blank(paged.linesOfSlot(slot).first) shouldBe false }
                    }
                }
            }
        }
    }

    @Test
    fun conUnaColumnaCadaPaginaEsUnaColumna() {
        TEXTS.forEachIndexed { t, text ->
            val (geometry, paged) = laidOut(text, columns = 1)
            withClue("texto $t") {
                paged.pageCount shouldBe paged.slotCount
                (0 until paged.pageCount).forEach { page ->
                    paged.slotsOf(page).toList() shouldContainExactly listOf(page)
                    paged.linesOf(page) shouldBe paged.linesOfSlot(page)
                }
                textFits(paged, geometry)
            }
        }
    }

    /**
     * Lo que el dibujo de la página lee de cada columna en cada redibujo —dónde empieza y dónde acaba— no
     * asigna nada (docs/02 §5: cero asignaciones en el bucle de fotograma). En el modo 5 y con el
     * marcapasos la página se redibuja cada vez que el reloj cambia de ítem.
     */
    @Test
    fun loQueElDibujoLeeDeCadaColumnaNoAsigna() {
        val threads = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue(threads?.isThreadAllocatedMemorySupported == true && threads.isThreadAllocatedMemoryEnabled)
        val (_, paged) = laidOut(TEXTS.first(), columns = 2)
        val thread = Thread.currentThread().id
        var sink = 0f
        val before = checkNotNull(threads).getThreadAllocatedBytes(thread)
        repeat(DRAWS) {
            // como `drawPage`: las columnas de cada página, con sus extremos en enteros
            for (page in 0 until paged.pageCount) {
                for (slot in page * paged.columns until paged.endSlotOf(page)) {
                    sink += paged.slotTop(slot) + paged.slotBottom(slot)
                }
            }
        }
        val allocated = threads.getThreadAllocatedBytes(thread) - before
        sink shouldBeGreaterThan 0f
        allocated shouldBeLessThan ALLOCATION_NOISE_BYTES
    }

    /**
     * Lo que se ve de cada columna cabe en la página: hasta su último renglón con texto. El hueco de un
     * párrafo que se quedó al final puede sobrar por abajo, donde no se ve nada.
     */
    private fun textFits(
        paged: PagedLayout,
        geometry: PageGeometry,
    ) {
        (0 until paged.slotCount).forEach { slot ->
            val last = paged.linesOfSlot(slot).last { !paged.blank(it) }
            withClue("columna $slot") {
                (paged.layout.getLineBottom(last) - paged.slotTop(slot)) shouldBeLessThanOrEqual geometry.pageHeight
            }
        }
    }

    /** Un renglón sin nada que ver: el hueco de un salto de párrafo. */
    private fun PagedLayout.blank(line: Int): Boolean =
        layout.getLineEnd(line, visibleEnd = true) <= layout.getLineStart(line)

    /** [text] maquetado como lo maqueta la ruta del modo 1, en [columns] columnas. */
    private fun laidOut(
        text: String,
        columns: Int,
    ): Pair<PageGeometry, PagedLayout> {
        val context = RuntimeEnvironment.getApplication()
        val density = Density(context)
        val measurer = TextMeasurer(createFontFamilyResolver(context), density, LayoutDirection.Ltr, cacheSize = 0)
        val geometry =
            pageGeometry(WIDTH_DP * density.density, HEIGHT_DP * density.density, density, MARGIN_DP, columns)
        val layout = measurer.measure(
            text,
            pagedTextStyle(),
            constraints = Constraints(maxWidth = geometry.columnWidth.toInt()),
        )
        return geometry to PagedLayout(layout, geometry.pageHeight, geometry.columns)
    }

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        const val MARGIN_DP = 24

        /** Los párrafos del cuerpo, de una frase cada uno: tantos huecos como párrafos, contando la entrada. */
        const val PARAGRAPHS = 16

        const val SENTENCE =
            "El agua que se extrae de un acuífero más deprisa de lo que se repone deja huecos que la " +
                "arcilla cierra al compactarse, y el suelo de encima baja sin que nadie lo empuje."

        /** Cuántas veces se dibuja cada página en la prueba de las asignaciones: miles de redibujos. */
        const val DRAWS = 2_000

        /** Lo que puede asignar la propia medida; una asignación por columna y redibujo son cientos de KB. */
        const val ALLOCATION_NOISE_BYTES = 4_096L

        /** Hasta cuántas palabras lleva la entrada: más de las que llenan la distancia entre dos huecos. */
        const val SHIFTS = 30

        val TEXTS = (1..SHIFTS).map { words ->
            val lead = SENTENCE.split(" ").let { w -> List(words) { w[it % w.size] } }.joinToString(" ")
            (listOf(lead) + List(PARAGRAPHS) { SENTENCE }).joinToString("\n\n")
        }
    }
}
