package app.lectio.feature.library

import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.text.difficultyLabel
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.numericDouble
import io.kotest.property.checkAll
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * El mapeo de la biblioteca (docs/05 §6): lo que se dice de la última lectura, el progreso y cómo
 * los filtros de la pantalla se traducen a los del dominio.
 *
 * Los tramos de dificultad se comprueban contra `difficultyLabel` de `:core:ui`, no contra los
 * números que escribió este módulo: el invariante es que el filtro y la etiqueta partan el
 * intervalo por el mismo sitio, para que ningún texto salga en «fácil» con «media» escrito al lado.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class LibraryMappingTest : StringSpec({

    val madrid = ZoneId.of("Europe/Madrid")
    val now = Instant.parse("2026-09-20T09:00:00Z")

    "sin ninguna lectura no se dice nada de cuándo se leyó" {
        lastReadOf(at = null, now = now, zone = madrid) shouldBe null
    }

    "el mismo día es hoy, aunque el instante sea de ayer en UTC" {
        // 23:30 UTC del 19 son las 01:30 del 20 en Madrid: «hoy» es el día del usuario, no el del reloj.
        lastReadOf(Instant.parse("2026-09-19T23:30:00Z"), now, madrid) shouldBe LastRead.Today
    }

    "lo reciente se cuenta en días" {
        listOf(1, 3, 30).forEach { days ->
            val at = now.minusSeconds(days * SECONDS_PER_DAY)
            withClue("hace $days días") {
                lastReadOf(at, now, madrid) shouldBe LastRead.DaysAgo(days)
            }
        }
    }

    "más atrás del límite se da la fecha" {
        val at = now.minusSeconds(31 * SECONDS_PER_DAY)
        lastReadOf(at, now, madrid) shouldBe LastRead.OnDate(LocalDate.of(2026, 8, 20).toEpochDay())
    }

    "el límite de días es configurable" {
        val presentation = LibraryPresentation(relativeDays = 2)
        val at = now.minusSeconds(3 * SECONDS_PER_DAY)
        lastReadOf(at, now, madrid, presentation) shouldBe
            LastRead.OnDate(LocalDate.of(2026, 9, 17).toEpochDay())
    }

    "un texto de la biblioteca se traduce a lo que se pinta" {
        val entry = Fixtures.entry(
            text = Fixtures.text(title = "Sobre la memoria", genre = TextGenre.ENSAYO, difficultyScore = 0.7),
            chunkCount = 12,
            chunksRead = 4,
            lastReadAt = now.minusSeconds(SECONDS_PER_DAY),
        )

        val item = entry.toItem(now, madrid)

        item.title shouldBe "Sobre la memoria"
        item.genre shouldBe I18nR.string.genre_ensayo
        item.difficulty shouldBe 0.7f
        item.difficultyLabel shouldBe I18nR.string.difficulty_hard
        item.chunksRead shouldBe 4
        item.chunkCount shouldBe 12
        item.finished shouldBe false
        item.readWholeBeforeChunks shouldBe false
        item.lastRead shouldBe LastRead.DaysAgo(1)
    }

    "un texto leído entero antes de los trozos lo dice, y sigue sin terminar" {
        // El dominio lo distingue de un texto sin leer (`LibraryEntry.readWholeBeforeChunks`): la
        // lista lo dice con esas palabras en lugar de «0 de 6 trozos», y el filtro «sin terminar»
        // lo sigue enseñando porque releerlo por trozos sigue pendiente.
        val item = Fixtures.entry(chunkCount = 6, chunksRead = 0, readWholeBeforeChunks = true)
            .toItem(now, madrid)

        item.readWholeBeforeChunks shouldBe true
        item.chunksRead shouldBe 0
        item.finished shouldBe false
    }

    "leídos todos los trozos, el texto está terminado" {
        Fixtures.entry(chunkCount = 7, chunksRead = 7).toItem(now, madrid).finished shouldBe true
    }

    "un texto sin trozos todavía no está terminado" {
        val item = Fixtures.entry(chunkCount = 0, chunksRead = 0).toItem(now, madrid)
        item.finished shouldBe false
        item.chunkCount shouldBe 0
    }

    "un autor en blanco es no tener autor" {
        Fixtures.entry(text = Fixtures.text(author = "  ")).toItem(now, madrid).author shouldBe null
    }

    "una dificultad fuera de 0..1 no desborda la barra" {
        Fixtures.entry(text = Fixtures.text(difficultyScore = 1.4)).toItem(now, madrid).difficulty shouldBe 1f
        Fixtures.entry(text = Fixtures.text(difficultyScore = -0.2)).toItem(now, madrid).difficulty shouldBe 0f
    }

    "cada dificultad cae en un solo tramo, y es el que dice su etiqueta" {
        // La semilla va fija: el plugin de los motores la pone para :engine:*, aquí no hay quien lo haga
        // (.claude/rules/tests.md: nada de aleatoriedad sin semilla).
        checkAll(PropTestConfig(seed = SEED, iterations = 500), Arb.numericDouble(0.0, 1.0)) { score ->
            val bands = DifficultyBand.entries.filter { score in it.range(LibraryPresentation.DEFAULT) }
            withClue("$score") {
                bands.size shouldBe 1
                bands.single().label shouldBe difficultyLabel(score)
            }
        }
    }

    "los filtros de la pantalla son los del dominio" {
        val filters = LibraryFilters(
            query = "  memoria ",
            genres = setOf(TextGenre.ENSAYO, TextGenre.DIVULGACION),
            difficulty = DifficultyBand.HARD,
            unfinishedOnly = true,
        )

        val filter = filters.toDomain()

        filter.query shouldBe "memoria"
        filter.genres shouldBe setOf(TextGenre.ENSAYO, TextGenre.DIVULGACION)
        filter.difficulty shouldBe LibraryPresentation.DEFAULT.hardFrom..1.0
        filter.unfinishedOnly shouldBe true
    }

    "sin nada elegido, el dominio no filtra nada" {
        val filter = LibraryFilters().toDomain()
        filter.query shouldBe ""
        filter.genres shouldBe emptySet()
        filter.difficulty shouldBe null
        filter.unfinishedOnly shouldBe false
    }

    "una búsqueda de espacios no es un filtro" {
        LibraryFilters(query = "   ").active shouldBe false
    }

    "cualquier otra elección sí es un filtro" {
        LibraryFilters(query = "ma").active shouldBe true
        LibraryFilters(genres = setOf(TextGenre.NOTICIAS)).active shouldBe true
        LibraryFilters(difficulty = DifficultyBand.EASY).active shouldBe true
        LibraryFilters(unfinishedOnly = true).active shouldBe true
    }

    "sin textos y sin filtros, la biblioteca está vacía; con filtros, es que no coincide ninguno" {
        val empty = LibraryUiState(loading = false)
        empty.empty shouldBe true
        empty.noMatches shouldBe false

        val query = LibraryFilters(query = "zz")
        val filtered = LibraryUiState(loading = false, filters = query, appliedFilters = query)
        filtered.empty shouldBe false
        filtered.noMatches shouldBe true
    }

    // Mientras se escribe, lo elegido va por delante de lo consultado: decidir con lo elegido
    // pondría «Ningún texto coincide» sobre una lista vacía que todavía no se ha buscado.
    "lo que se está escribiendo no decide todavía si no coincide nada" {
        val typing = LibraryUiState(loading = false, filters = LibraryFilters(query = "zz"))

        typing.noMatches shouldBe false
        typing.empty shouldBe true
    }

    "mientras carga no se dice ni que está vacía ni que no coincide nada" {
        val loading = LibraryUiState(loading = true)
        loading.empty shouldBe false
        loading.noMatches shouldBe false
    }
})

private const val SECONDS_PER_DAY = 86_400L
private const val SEED = 20_260_920L
