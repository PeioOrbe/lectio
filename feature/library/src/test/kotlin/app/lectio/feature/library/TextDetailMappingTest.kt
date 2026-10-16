package app.lectio.feature.library

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.BookProgresses
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ReadingSuggestion
import app.lectio.domain.Removal
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.TextOverview
import app.lectio.domain.TextReading
import app.lectio.engine.ingest.QualityConfig
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * El mapeo de la ficha (docs/05 §6): seguir o repetir (docs/10 §70d), los capítulos con sus trozos
 * (§65b), el aviso de calidad de la extracción (docs/05 §7), qué se dice al quitar un texto
 * (docs/03 §2.1), sus lecturas con su comprensión (fase 6) y, en un texto propio, seguir de corrido con
 * el lugar en el libro (fase 9).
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

    "las lecturas salen con su trozo, su sesión y su paso si tenía plan, y su día en la zona del dispositivo" {
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter(null, "", listOf(Fixtures.chunk("s1", 0, read = true), Fixtures.chunk("s2", 1))),
            ),
        )
        val readings = listOf(
            reading("f", 5, "s2", SessionPlanKind.FULL, 11, ReadingMode.RSVP_ORP, startedAt = "2026-09-23T23:30:00Z"),
            reading("l", 0, "s1", SessionPlanKind.READING, 1, ReadingMode.RSVP, completed = false),
        )

        val rows = overview.toContent(expanded = null, readings = readings, zone = ZoneId.of("Europe/Madrid")).readings

        rows.map { it.key } shouldBe listOf("f#5", "l#0")
        rows[0].apply {
            withClue("a las 23:30 UTC ya es el 24 en Madrid: el día es el del usuario") {
                epochDay shouldBe LocalDate.of(2026, 9, 24).toEpochDay()
            }
            chunkNumber shouldBe 2
            chunkCount shouldBe 2
            plan shouldBe SessionPlanKind.FULL
            stepNumber shouldBe 6
            stepCount shouldBe 11
            mode shouldBe ReadingMode.RSVP_ORP
            finished shouldBe true
        }
        rows[1].apply {
            withClue("una lectura de un texto no dice paso: su sesión no tiene plan") {
                stepNumber.shouldBeNull()
                stepCount.shouldBeNull()
            }
            chunkNumber shouldBe 1
            finished shouldBe false
        }
    }

    "un trozo que ya no está entre los del texto, o el texto entero de la fase 1, sale sin número" {
        val overview = Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", listOf(Fixtures.chunk("s1", 0)))))
        val rows = overview.toContent(
            expanded = null,
            readings = listOf(
                reading("a", 0, "otro", SessionPlanKind.READING, 1, ReadingMode.RSVP),
                reading("b", 0, null, SessionPlanKind.READING, 1, ReadingMode.RSVP),
            ),
        ).readings
        rows.map { it.chunkNumber } shouldBe listOf(null, null)
    }

    "la comprensión: «sin medir» sin ella, porcentaje bruto con una medida y recuento con menos de cuatro ítems" {
        val overview = Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", listOf(Fixtures.chunk("s1", 0)))))
        fun scoreOf(reading: TextReading) =
            overview.toContent(expanded = null, readings = listOf(reading)).readings.single().comprehension

        val base = reading("a", 0, "s1", SessionPlanKind.READING, 1, ReadingMode.RSVP)
        scoreOf(base) shouldBe ReadingScore.NotMeasured
        scoreOf(base.copy(step = base.step.copy(comprehension = 0.834), scoredItems = 6, correctItems = 5)) shouldBe
            ReadingScore.Percent(83)
        withClue("docs/06 §7: con tres ítems, «2 de 3», no «67 %»") {
            scoreOf(base.copy(step = base.step.copy(comprehension = 0.66), scoredItems = 3, correctItems = 2)) shouldBe
                ReadingScore.Count(correct = 2, of = 3)
        }
        withClue("sin respuestas que contar, lo que se guardó: «0 de 0» no diría nada") {
            scoreOf(base.copy(step = base.step.copy(comprehension = 0.5), scoredItems = 0, correctItems = 0)) shouldBe
                ReadingScore.Percent(50)
        }
    }

    "una continuación que llegó al final dejó el trozo leído: no sale «sin terminar» aunque no sea completa" {
        val overview = Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", listOf(Fixtures.chunk("s1", 0)))))
        val continued = reading("c", 0, "s1", SessionPlanKind.READING, 1, ReadingMode.RSVP, completed = false)
            .let { it.copy(step = it.step.copy(continuedToEnd = true)) }

        overview.toContent(expanded = null, readings = listOf(continued)).readings.single().finished shouldBe true
    }

    "un texto propio va de corrido y lleva su lugar en el libro; uno curado sigue trozo a trozo, sin lugar" {
        val chunks = listOf(Fixtures.chunk("s1", 0, read = true), Fixtures.chunk("s2", 1))
        val place = BookPlaceLabel("2. Lo que se sabe", page = 132, pageCount = 300, percent = 44, finished = false)
        fun contentOf(curated: Boolean) = Fixtures.overview(
            text = Fixtures.text(isCurated = curated),
            chapters = listOf(Fixtures.chapter("c1", "2. Lo que se sabe", chunks)),
            chunksRead = 1,
            continueWith = chunks[1],
        ).toContent(expanded = null, place = place)

        val own = contentOf(curated = false)
        own.continuous shouldBe true
        own.place shouldBe place

        val curated = contentOf(curated = true)
        curated.continuous shouldBe false
        curated.place.shouldBeNull()
        withClue("el curado sigue abriendo el trozo, con su número") {
            curated.continueWith shouldBe ChunkTarget("s2", number = 2, total = 2, chapterLabel = "")
        }
    }

    "con trozos leídos detrás del de seguir no hay lugar: su porcentaje sería una posición y no lo leído" {
        // se leyeron el 2 y el 3 desde la lista; seguir vuelve al 1, que está al 0 % del libro
        val chunks = listOf(
            Fixtures.chunk("s1", 0),
            Fixtures.chunk("s2", 1, read = true),
            Fixtures.chunk("s3", 2, read = true),
        )
        val content = Fixtures.overview(
            chapters = listOf(Fixtures.chapter(null, "", chunks)),
            chunksRead = 2,
            continueWith = chunks[0],
            repeat = chunks[2],
        ).toContent(expanded = null, place = BookPlaceLabel("", null, null, percent = 0, finished = false))

        content.continuous shouldBe true
        content.continueWith?.segmentId shouldBe "s1"
        withClue("«Vas por el 0 %» con dos de tres trozos leídos se leería como avance") {
            content.place.shouldBeNull()
        }
    }

    "terminado no hay lugar bajo «Seguir leyendo»: no hay por dónde seguir y lo dice «Terminado»" {
        val done = listOf(Fixtures.chunk("s1", 0, read = true))
        val content = Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", done)), chunksRead = 1)
            .toContent(expanded = null, place = BookPlaceLabel("", null, null, percent = 100, finished = true))

        content.continuous shouldBe true
        content.finished shouldBe true
        content.place.shouldBeNull()
    }

    "sin ninguna lectura se empieza a leer; con un trozo leído o una lectura empezada, se sigue" {
        val chunks = listOf(Fixtures.chunk("s1", 0), Fixtures.chunk("s2", 1))
        val fresh = Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", chunks)), continueWith = chunks[0])
        val started = reading("a", 0, "s1", SessionPlanKind.READING, 1, ReadingMode.RSVP, completed = false)

        fresh.toContent(expanded = null).anyReading shouldBe false
        fresh.toContent(expanded = null, readings = listOf(started)).anyReading shouldBe true
        withClue("con las lecturas sin poder leerse, el trozo leído basta") {
            fresh.copy(chunksRead = 1).toContent(expanded = null).anyReading shouldBe true
        }
    }

    "el lugar sale del marcador: capítulo, página del PDF y porcentaje por palabras en la palabra siguiente" {
        // dos trozos de 500 palabras en un capítulo; se leyó el primero y 200 palabras del segundo
        val chapter = Fixtures.segment("c1", SegmentKind.CHAPTER, label = "2. Lo que se sabe").copy(charEnd = 5_000)
        val first = Fixtures.chunk("s1", 0, read = true)
        val second = Fixtures.chunk("s2", 1)
        fun progressOf(text: TextRecord) = BookProgresses.of(
            TextOverview(
                text = text,
                chapters = listOf(ChapterEntry(chapter, listOf(first, second))),
                chunkCount = 2,
                chunksRead = 1,
                suggestion = ReadingSuggestion(continueWith = second, repeat = first),
                lastSession = null,
                noteCount = 0,
            ),
            lastWord = 199,
        )
        // cuatro páginas del PDF, cada una 300 palabras después de la anterior
        val pdf = Fixtures.text(source = TextSource.PDF)
            .copy(pageMap = "pm1:0,0;1,300;2,600;3,900", sourcePageCount = 4)
        val pasted = Fixtures.text(source = TextSource.PASTED)

        withClue("la palabra 700 de 1.000 está en la tercera página, que empieza en la 600") {
            progressOf(pdf).toContent(expanded = null).place shouldBe
                BookPlaceLabel("2. Lo que se sabe", page = 3, pageCount = 4, percent = 70, finished = false)
        }
        withClue("sin mapa de páginas, el capítulo y el porcentaje") {
            progressOf(pasted).toContent(expanded = null).place shouldBe
                BookPlaceLabel("2. Lo que se sabe", page = null, pageCount = null, percent = 70, finished = false)
        }
    }
})

@Suppress("LongParameterList") // cada hecho de la lectura con su nombre; el test pone solo los suyos
private fun reading(
    sessionId: String,
    stepIndex: Int,
    segmentId: String?,
    plan: SessionPlanKind,
    stepCount: Int,
    mode: ReadingMode,
    completed: Boolean = true,
    startedAt: String = "2026-09-20T10:00:00Z",
) = TextReading(
    step = SessionStepRecord(
        sessionId = sessionId,
        stepIndex = stepIndex,
        kind = SessionStepRecord.kindFor(mode),
        mode = mode,
        textId = "t1",
        segmentId = segmentId,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
        startedAt = Instant.parse(startedAt),
        completed = completed,
    ),
    planKind = plan,
    stepCount = stepCount,
    scoredItems = 0,
    correctItems = 0,
)
