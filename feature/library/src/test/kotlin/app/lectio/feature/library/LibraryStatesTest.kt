package app.lectio.feature.library

import app.cash.turbine.test
import app.lectio.core.model.TextGenre
import app.lectio.domain.LibraryEntry
import app.lectio.domain.LibraryFilter
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

/**
 * Lo elegido y lo consultado (docs/05 §6): el campo de búsqueda y los filtros se pintan con lo que el usuario acaba de
 * hacer; la lista llega cuando el dominio contesta.
 *
 * El invariante que se prueba es el que costaba letras al escribir: **el `filters` del estado es siempre el último
 * elegido**, sin esperar a ninguna consulta. Cuando el texto del campo salía de la respuesta del dominio, cada tecla lo
 * repintaba con el valor anterior.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryStatesTest : StringSpec({

    "lo que se escribe está en el estado antes de que el dominio conteste" {
        runTest {
            val world = World()

            world.states(backgroundScope).test {
                awaitItem().filters.query shouldBe ""

                world.chosen.value = LibraryFilters(query = "m")
                val typed = awaitItem()
                typed.filters.query shouldBe "m"
                // Todavía no ha habido consulta: la lista y el filtro con el que se sacó son los de antes.
                typed.appliedFilters.query shouldBe ""
                world.asked shouldContainExactly listOf("")

                advanceTimeBy(DEBOUNCE + 1)
                val queried = awaitItem()
                queried.filters.query shouldBe "m"
                queried.appliedFilters.query shouldBe "m"
                world.asked shouldContainExactly listOf("", "m")

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "escribir deprisa consulta una vez, no una por tecla" {
        runTest {
            val world = World()
            val word = "memoria"

            world.states(backgroundScope).test {
                awaitItem()

                word.indices.forEach { index ->
                    val typed = word.take(index + 1)
                    world.chosen.value = LibraryFilters(query = typed)
                    awaitItem().filters.query shouldBe typed
                    advanceTimeBy(DEBOUNCE / 2)
                }
                advanceTimeBy(DEBOUNCE + 1)

                awaitItem().appliedFilters.query shouldBe word
                world.asked shouldContainExactly listOf("", word)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "un filtro que no se escribe no espera a nadie" {
        runTest {
            val world = World()

            world.states(backgroundScope).test {
                awaitItem()

                world.chosen.value = LibraryFilters(genres = setOf(TextGenre.ENSAYO))
                val chosen = awaitItem()
                chosen.filters.genres shouldBe setOf(TextGenre.ENSAYO)

                // Sin búsqueda escrita la consulta sale sin espera, así que el género elegido llega a
                // `appliedFilters` en este mismo estado o en el siguiente, sin mover el reloj.
                val applied = if (chosen.appliedFilters.genres.isEmpty()) awaitItem() else chosen
                applied.appliedFilters.genres shouldBe setOf(TextGenre.ENSAYO)
                world.asked.last() shouldBe ""

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "la lista del dominio se traduce a filas, y un libro sin su lugar todavía no inventa número" {
        runTest {
            val world = World()
            world.entries.value = listOf(
                Fixtures.entry(
                    text = Fixtures.text(id = "t1", title = "Sobre la memoria"),
                    chunkCount = 12,
                    chunksRead = 4,
                    lastReadAt = NOW.minusSeconds(SECONDS_PER_DAY),
                ),
            )

            world.states(backgroundScope).test {
                val state = awaitItem()

                state.loading shouldBe false
                state.books.map { it.title } shouldContainExactly listOf("Sobre la memoria")
                state.books.single().lastRead shouldBe LastRead.DaysAgo(1)
                state.books.single().where shouldBe BookWhere.Reading

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "abrir la hoja de filtros no vuelve a consultar nada" {
        runTest {
            val world = World()

            world.states(backgroundScope).test {
                awaitItem().filtersOpen shouldBe false

                world.view.value = LibraryView(filtersOpen = true)
                awaitItem().filtersOpen shouldBe true
                world.asked shouldContainExactly listOf("")

                cancelAndIgnoreRemainingEvents()
            }
        }
    }
})

/** El dominio de mentira: una lista que se puede cambiar y el registro de lo que se le preguntó. */
private class World {
    val chosen = MutableStateFlow(LibraryFilters())
    val view = MutableStateFlow(LibraryView())
    val entries = MutableStateFlow(emptyList<LibraryEntry>())
    val asked = mutableListOf<String>()

    fun states(scope: CoroutineScope): Flow<LibraryUiState> = libraryStates(
        chosen = chosen,
        view = view,
        sources = LibrarySources(
            library = { filter: LibraryFilter ->
                asked += filter.query
                entries
            },
        ),
        env = LibraryEnv(
            clock = Clock.fixed(NOW, ZoneId.of("Europe/Madrid")),
            locale = Locale.forLanguageTag("es-ES"),
            presentation = LibraryPresentation(searchDebounceMillis = DEBOUNCE),
        ),
        scope = scope,
    )
}

private const val DEBOUNCE = 150L
private const val SECONDS_PER_DAY = 86_400L
private val NOW: Instant = Instant.parse("2026-09-20T09:00:00Z")
