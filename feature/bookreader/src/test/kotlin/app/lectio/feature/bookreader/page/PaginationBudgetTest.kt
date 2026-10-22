package app.lectio.feature.bookreader.page

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.ComfortPreferences
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * Los presupuestos de la paginación (§4 «Presupuestos» 🟦) medidos con `System.nanoTime` sobre un capítulo de
 * unas 12.000 palabras, en Robolectric: **orientativos**. Robolectric mide con la maquetación nativa del PC,
 * no con la del móvil, y la primera medida carga la letra; los de verdad se toman en el AVD de la tableta (D4)
 * y en la Galaxy Tab (capa F). Por eso aquí no se exige ningún tiempo: se escriben en la salida del test, con
 * la marca [MARK], para leerlos en el informe de Gradle.
 *
 * Lo que sí se exige es lo que no depende de la máquina: que pasar página a una vecina ya montada no mida
 * nada, y que tras «Aa» la página nueva siga llevando el mismo sitio.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaginationBudgetTest {
    private val scope = CoroutineScope(SupervisorJob())
    private val factory = PaginatorFactory(RuntimeEnvironment.getApplication())

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun presupuestosSobreUnCapituloDeDoceMilPalabras(): Unit = runBlocking {
        val input = ComfortBooks.book(SEED, words = listOf(600, CHAPTER_WORDS, 600))
        val chapter = input.chapters[1]
        val bookmark = ComfortBooks.wordAt(input.body, chapter.bodyStart, chapter.bodyEnd, BOOKMARK)
        // la letra se carga una vez por proceso: una fuente de calentamiento, para no medir eso
        factory.create(input, ComfortBooks.phone(), scope).close()

        val opened = System.nanoTime()
        val source = factory.create(input, ComfortBooks.phone(), scope) as BookPaginator
        val created = System.nanoTime()
        val page = source.pageAt(bookmark)
        val shown = System.nanoTime()
        withTimeout(TIMEOUT_MS) { source.chapterPageCounts.first { chapter.index in it } }
        val whole = System.nanoTime()
        withTimeout(TIMEOUT_MS) { source.idle.first { it } }

        val turning = System.nanoTime()
        val next = source.next(page).shouldNotBeNull()
        val turned = System.nanoTime()
        val turnMeasures = source.measuredByLastRequest

        val half = ComfortBooks.wordAt(input.body, chapter.bodyStart, chapter.bodyEnd, HALF)
        val fresh = factory.create(input, ComfortBooks.phone(), scope)
        val halfStart = System.nanoTime()
        fresh.pageAt(half)
        val halfDone = System.nanoTime()
        fresh.close()

        val aaStart = System.nanoTime()
        val bigger = factory.create(input, ComfortBooks.phone(ComfortPreferences(fontSizeSp = 21f)), scope)
        val again = bigger.pageAt(next.startOffset)
        val aaDone = System.nanoTime()

        report("crear la fuente (geometría)", created - opened, budget = null)
        report("primera página en el marcador, al 60 % del capítulo", shown - opened, budget = FIRST_PAGE_MS)
        report("capítulo de ~$CHAPTER_WORDS palabras entero, de fondo", whole - opened, budget = null)
        report("~6.000 palabras cortadas para aterrizar a la mitad", halfDone - halfStart, budget = SECTION_MS)
        report("pasar página ($turnMeasures bloques medidos)", turned - turning, budget = null)
        report("volver a ver la página tras «Aa» (letra a 21 sp)", aaDone - aaStart, budget = AA_MS)

        turnMeasures shouldBe 0
        (again.startOffset <= next.startOffset && next.startOffset < again.endOffset) shouldBe true
    }

    private fun report(
        what: String,
        nanos: Long,
        budget: Long?,
    ) {
        val millis = nanos / NANOS_PER_MILLI
        val against = budget?.let { " (presupuesto: ≤ $it ms)" }.orEmpty()
        println("$MARK $what: $millis ms$against")
    }

    private companion object {
        const val SEED = 20_261_017L
        const val CHAPTER_WORDS = 12_000
        const val BOOKMARK = 0.6
        const val HALF = 0.5
        const val TIMEOUT_MS = 300_000L
        const val NANOS_PER_MILLI = 1_000_000L

        /** La marca de las líneas de los presupuestos en la salida del test. */
        const val MARK = "[presupuestos C2-a]"

        const val FIRST_PAGE_MS = 300L
        const val SECTION_MS = 200L
        const val AA_MS = 250L
    }
}
