package app.lectio.feature.library

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextSource
import app.lectio.domain.Removal
import app.lectio.domain.SessionLifecycle
import app.lectio.engine.ingest.QualityConfig
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * El mapeo de la ficha (docs/05 §6): seguir o repetir (docs/10 §70d), los capítulos con sus trozos
 * (§65b), el aviso de calidad de la extracción (docs/05 §7) y qué se dice al quitar un texto
 * (docs/03 §2.1).
 */
class TextDetailMappingTest : StringSpec({

    "un texto con capítulos sale con sus trozos numerados sobre el texto entero" {
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter("c1", "1. Primero", listOf(Fixtures.chunk("s1", 0, read = true))),
                Fixtures.chapter("c2", "2. Segundo", listOf(Fixtures.chunk("s2", 1), Fixtures.chunk("s3", 2))),
            ),
            chunksRead = 1,
        )

        val content = overview.toContent(expanded = null)

        content.chapters.map { it.label } shouldBe listOf("1. Primero", "2. Segundo")
        content.chapters[1].chunks.map { it.number } shouldBe listOf(2, 3)
        content.chapters[0].chunks.single().read shouldBe true
        content.needsSegments shouldBe false
        content.finished shouldBe false
    }

    "sin haber tocado nada, se despliega el capítulo del trozo por el que toca seguir" {
        val next = Fixtures.chunk("s2", 1, label = "2. Segundo")
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter("c1", "1. Primero", listOf(Fixtures.chunk("s1", 0, read = true))),
                Fixtures.chapter("c2", "2. Segundo", listOf(next)),
            ),
            chunksRead = 1,
            continueWith = next,
        )

        val content = overview.toContent(expanded = null)

        content.chapters.single { it.id == "c2" }.expanded shouldBe true
        content.chapters.single { it.id == "c1" }.expanded shouldBe false
    }

    "lo que el usuario despliega manda sobre lo que la ficha abrió sola" {
        val next = Fixtures.chunk("s2", 1, label = "2. Segundo")
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter("c1", "1. Primero", listOf(Fixtures.chunk("s1", 0, read = true))),
                Fixtures.chapter("c2", "2. Segundo", listOf(next)),
            ),
            continueWith = next,
        )

        val content = overview.toContent(expanded = setOf("c1"))

        content.chapters.single { it.id == "c1" }.expanded shouldBe true
        content.chapters.single { it.id == "c2" }.expanded shouldBe false
    }

    "un texto sin títulos enseña sus trozos sin nada que plegar" {
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter(null, "", listOf(Fixtures.chunk("s1", 0), Fixtures.chunk("s2", 1))),
            ),
        )

        val section = overview.toContent(expanded = emptySet()).chapters.single()

        section.id shouldBe ""
        section.label shouldBe ""
        section.collapsible shouldBe false
        section.expanded shouldBe true
    }

    // Lo que va antes del primer título es «un capítulo sin etiqueta» (SegmentPlanner): el prólogo
    // o la dedicatoria de casi cualquier libro con capítulos. Tiene segmento, así que no es «un
    // texto sin títulos», pero tampoco tiene cabecera que tocar: si sus trozos salieran plegados,
    // no habría manera de abrirlos.
    "el capítulo anterior al primer título enseña sus trozos aunque nadie lo haya desplegado" {
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter("c0", "", listOf(Fixtures.chunk("s1", 0), Fixtures.chunk("s2", 1))),
                Fixtures.chapter("c1", "1. Primero", listOf(Fixtures.chunk("s3", 2))),
            ),
        )

        val content = overview.toContent(expanded = emptySet())
        val prologue = content.chapters.single { it.id == "c0" }

        prologue.label shouldBe ""
        prologue.collapsible shouldBe false
        prologue.expanded shouldBe true
        prologue.chunks.map { it.number } shouldBe listOf(1, 2)
        content.chapters.single { it.id == "c1" }.collapsible shouldBe true
    }

    "un capítulo con título se pliega, y empieza plegado si nadie lo ha abierto" {
        val overview = Fixtures.overview(
            chapters = listOf(Fixtures.chapter("c1", "1. Primero", listOf(Fixtures.chunk("s1", 0)))),
        )

        val section = overview.toContent(expanded = emptySet()).chapters.single()

        section.collapsible shouldBe true
        section.expanded shouldBe false
    }

    "seguir y repetir llevan el número del trozo, su total y la etiqueta de su capítulo" {
        val chapter = "2. Lo que se sabe"
        val chunks = listOf(
            Fixtures.chunk("s1", 0, read = true, label = chapter),
            Fixtures.chunk("s2", 1, read = true, label = chapter),
            Fixtures.chunk("s3", 2, read = true, label = chapter),
            Fixtures.chunk("s4", 3, label = chapter),
        )
        val overview = Fixtures.overview(
            chapters = listOf(Fixtures.chapter("c1", chapter, chunks)),
            chunksRead = 3,
            continueWith = chunks[3],
            repeat = chunks[2],
        )

        val content = overview.toContent(expanded = null)

        content.continueWith shouldBe ChunkTarget("s4", number = 4, total = 4, chapterLabel = chapter)
        content.repeat shouldBe ChunkTarget("s3", number = 3, total = 4, chapterLabel = chapter)
    }

    "leídos todos los trozos, la ficha está terminada y no propone seguir" {
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter(
                    null,
                    "",
                    listOf(Fixtures.chunk("s1", 0, read = true), Fixtures.chunk("s2", 1, read = true)),
                ),
            ),
            chunksRead = 2,
            repeat = Fixtures.chunk("s2", 1, read = true),
        )

        val content = overview.toContent(expanded = null)

        content.finished shouldBe true
        content.continueWith.shouldBeNull()
        content.repeat?.number shouldBe 2
    }

    "un texto de la fase 1 no tiene trozos: hay que trocearlo antes de leer" {
        val content = Fixtures.overview(chapters = emptyList()).toContent(expanded = null)

        content.needsSegments shouldBe true
        content.chapters.shouldBeEmpty()
        content.finished shouldBe false
    }

    "la calidad de la extracción solo se dice cuando baja del umbral (docs/05 §7)" {
        val avisa = Fixtures.overview(
            text = Fixtures.text(extractionQuality = 0.61),
            chapters = emptyList(),
        ).toContent(expanded = null)
        val calla = Fixtures.overview(
            text = Fixtures.text(extractionQuality = 0.93),
            chapters = emptyList(),
        ).toContent(expanded = null)

        avisa.header.lowQualityPercent shouldBe 61
        calla.header.lowQualityPercent.shouldBeNull()
    }

    "el aviso de la ficha usa el mismo umbral con el que se marca la sesión" {
        // el número está en un solo sitio (QualityConfig, la data class de la fórmula): la fórmula
        // está sin calibrar y va a revisarse, y escrito dos veces la pantalla avisaría por un lado y
        // la sesión se marcaría por otro (docs/05 §7, docs/03 §2.3). Se comprueba contra la data
        // class y no solo contra `SessionLifecycle`, que lo lee de ella: si alguien volviera a
        // escribir el 0,8 en la biblioteca, el test lo diría aunque los otros dos siguieran de acuerdo.
        LibraryPresentation.DEFAULT.qualityWarnBelow shouldBe QualityConfig().lowThreshold
        LibraryPresentation.DEFAULT.qualityWarnBelow shouldBe SessionLifecycle.LOW_EXTRACTION_QUALITY
    }

    "el umbral del aviso es configurable" {
        val content = Fixtures.overview(
            text = Fixtures.text(extractionQuality = 0.93),
            chapters = emptyList(),
        ).toContent(expanded = null, presentation = LibraryPresentation(qualityWarnBelow = 0.95))

        content.header.lowQualityPercent shouldBe 93
    }

    "la cabecera dice de dónde salió el texto y quién puso el género" {
        val propuesto = Fixtures.overview(
            text = Fixtures.text(source = TextSource.MARKDOWN, genreAssignedBy = AssignedBy.HEURISTIC),
            chapters = emptyList(),
        ).toContent(expanded = null).header
        val elegido = Fixtures.overview(
            text = Fixtures.text(source = TextSource.PASTED, genreAssignedBy = AssignedBy.USER),
            chapters = emptyList(),
        ).toContent(expanded = null).header

        propuesto.source shouldBe R.string.library_source_markdown
        propuesto.genreByUser shouldBe false
        elegido.source shouldBe R.string.library_source_pasted
        elegido.genreByUser shouldBe true
    }

    "un texto del corpus curado no se quita de la biblioteca" {
        val curado = Fixtures.overview(text = Fixtures.text(isCurated = true), chapters = emptyList())
        val propio = Fixtures.overview(text = Fixtures.text(isCurated = false), chapters = emptyList())

        curado.toContent(expanded = null).header.removable shouldBe false
        propio.toContent(expanded = null).header.removable shouldBe true
    }

    "las notas al pie se cuentan, no se leen (docs/10 §63b)" {
        Fixtures.overview(chapters = emptyList(), noteCount = 7).toContent(expanded = null).noteCount shouldBe 7
    }

    "la bibliografía apartada se cuenta como las notas (docs/10 §64b)" {
        // El dominio la guarda entrada por entrada: la ficha la enseña en su hoja, y ya no hace
        // falta apagar el limpiador para leerla.
        val content = Fixtures.overview(chapters = emptyList(), bibliographyCount = 34).toContent(expanded = null)

        content.bibliographyCount shouldBe 34
    }

    "un texto leído entero antes de los trozos lo dice, y no cuenta como terminado" {
        val overview = Fixtures.overview(
            chapters = listOf(Fixtures.chapter("c1", "1. Primero", listOf(Fixtures.chunk("s1", 0)))),
            readWholeBeforeChunks = true,
        )

        val content = overview.toContent(expanded = null)

        content.header.readWholeBeforeChunks shouldBe true
        // Ningún trozo está leído —no se inventan—, así que sigue sin terminar y el filtro «sin
        // terminar» lo enseña: lo que cambia es lo que se dice de él (`LibraryEntry`).
        content.header.chunksRead shouldBe 0
        content.finished shouldBe false
    }

    "quitar un texto con sesiones y borrar uno sin ellas no se dicen igual" {
        withClue("con sesiones") { removalMessage(Removal.REMOVED) shouldBe R.string.library_removed }
        withClue("sin sesiones") { removalMessage(Removal.DELETED) shouldBe R.string.library_deleted }
        withClue("curado: no se llega a ofrecer") { removalMessage(Removal.NOT_ALLOWED).shouldBeNull() }
    }
})
