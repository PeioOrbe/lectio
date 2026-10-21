package app.lectio.feature.library

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.BookProgresses
import app.lectio.domain.ChapterEntry
import app.lectio.domain.MeasureChoice
import app.lectio.domain.ReadingReservation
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
 * El mapeo de la ficha (docs/05 §6, capa E de la fase 11): los capítulos con su estado (G654), la línea de progreso
 * en sus casos (G643), el trozo que «Medir» propone y si el del marcador está empezado (G669), las pestañas de un
 * texto propio y su ausencia en un curado o un reservado (G653, G668), la cabecera (G640, G675), el aviso de
 * calidad de la extracción (docs/05 §7), qué se dice al quitar un texto (docs/03 §2.1) y sus lecturas con su
 * comprensión (fase 6).
 */
class TextDetailMappingTest : StringSpec({

    "cada capítulo dice si está leído o si es por donde se va, y el tramo sin título va con la etiqueta vacía" {
        val marker = Fixtures.chunk("s3", 2)
        val second = Fixtures.segment("c2", SegmentKind.CHAPTER, label = "Capítulo II", orderIndex = 3)
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter("c0", "", listOf(Fixtures.chunk("s1", 0, read = true))),
                Fixtures.chapter("c1", "Capítulo I", listOf(Fixtures.chunk("s2", 1, read = true), marker)),
                ChapterEntry(second, listOf(Fixtures.chunk("s4", 3))),
            ),
            chunksRead = 2,
            continueWith = marker,
        )

        val content = overview.toContent()

        content.chapters.map { it.label } shouldBe listOf("", "Capítulo I", "Capítulo II")
        content.chapters.map { it.state } shouldBe listOf(ChapterState.READ, ChapterState.HERE, ChapterState.NONE)
        withClue("se abre en el comienzo del capítulo, en offsets del cuerpo") {
            content.chapters.last().bodyStart shouldBe second.charStart
        }
        withClue("«18 capítulos» cuenta los que tienen título") { content.header.chapterCount shouldBe 2 }
    }

    "un texto sin capítulos con título no tiene filas de capítulos" {
        val overview = Fixtures.overview(
            chapters = listOf(Fixtures.chapter(null, "", listOf(Fixtures.chunk("s1", 0), Fixtures.chunk("s2", 1)))),
        )

        val content = overview.toContent()

        content.chapters.shouldBeEmpty()
        content.header.chapterCount shouldBe 0
    }

    "el trozo que se mide y el que se repite llevan su número en el libro y dentro de su capítulo" {
        val chapter = "Capítulo VII"
        val chunks = listOf(
            Fixtures.chunk("s1", 0, read = true),
            Fixtures.chunk("s2", 1, read = true),
            Fixtures.chunk("s3", 2),
            Fixtures.chunk("s4", 3),
        )
        val overview = Fixtures.overview(
            chapters = listOf(
                Fixtures.chapter("c6", "Capítulo VI", chunks.take(1)),
                Fixtures.chapter("c7", chapter, chunks.drop(1)),
            ),
            chunksRead = 2,
            continueWith = chunks[2],
            repeat = chunks[1],
        )

        val content = overview.toContent(MeasureChoice(fresh = chunks[3], startedMarker = null))

        content.measure shouldBe ChunkTarget(
            "s4",
            number = 4,
            total = 4,
            chapterLabel = chapter,
            numberInChapter = 3,
            chunksInChapter = 3,
        )
        content.repeat shouldBe ChunkTarget(
            "s2",
            number = 2,
            total = 4,
            chapterLabel = chapter,
            numberInChapter = 1,
            chunksInChapter = 3,
        )
    }

    "G669: «Medir» propone el trozo sin empezar y dice el número del del marcador si ya tiene palabras leídas" {
        val chunks = listOf(Fixtures.chunk("s1", 0), Fixtures.chunk("s2", 1), Fixtures.chunk("s3", 2))
        val overview = Fixtures.overview(
            chapters = listOf(Fixtures.chapter(null, "", chunks)),
            continueWith = chunks[0],
        )

        val started = overview.toContent(MeasureChoice(fresh = chunks[1], startedMarker = chunks[0]))
        started.measure?.segmentId shouldBe "s2"
        started.startedMarker shouldBe 1
        started.measureUnknown shouldBe false

        val none = overview.toContent(MeasureChoice(fresh = null, startedMarker = chunks[0]))
        none.measure.shouldBeNull()
        none.startedMarker shouldBe 1

        withClue("si no se pudo mirar, no se afirma que no quede ninguno: se dice que no se pudo") {
            val unknown = overview.toContent(measure = null)
            unknown.measure.shouldBeNull()
            unknown.measureUnknown shouldBe true
        }
    }

    "un texto propio troceado tiene las cuatro pestañas; un curado y uno sin trozos, ninguna" {
        val chunks = listOf(Fixtures.chunk("s1", 0))
        fun contentOf(text: TextRecord) =
            Fixtures.overview(text = text, chapters = listOf(Fixtures.chapter(null, "", chunks))).toContent()

        contentOf(Fixtures.text(isCurated = false)).tabs shouldBe DetailTab.entries
        val curated = contentOf(Fixtures.text(isCurated = true).copy(reservedFor = ImportProvenance.NO_RESERVATION))
        curated.tabs.shouldBeEmpty()
        curated.continuous shouldBe false
        curated.reservation.shouldBeNull()
        Fixtures.overview(chapters = emptyList()).toContent().tabs.shouldBeEmpty()
    }

    "G668: un reservado no ofrece nada que leer: ni el trozo que se mide, ni repetir, ni pestañas" {
        val chunk = Fixtures.chunk("s1", 0, read = true)
        fun contentOf(reservedFor: String) = Fixtures.overview(
            text = Fixtures.text(isCurated = true).copy(reservedFor = reservedFor),
            chapters = listOf(Fixtures.chapter(null, "", listOf(chunk))),
            chunksRead = 1,
            repeat = chunk,
        ).toContent(MeasureChoice(fresh = chunk, startedMarker = chunk))

        listOf(
            CorpusReservation.BASELINE.name to ReadingReservation.BASELINE,
            CorpusReservation.TRANSFER.name to ReadingReservation.TRANSFER,
            ImportProvenance.UNKNOWN to ReadingReservation.UNKNOWN,
        ).forEach { (reservedFor, reservation) ->
            withClue(reservedFor) {
                val content = contentOf(reservedFor)
                content.reservation shouldBe reservation
                content.measure.shouldBeNull()
                content.startedMarker.shouldBeNull()
                content.repeat.shouldBeNull()
                content.tabs.shouldBeEmpty()
                withClue("no es que no se pudiera mirar: no se mira") { content.measureUnknown shouldBe false }
            }
        }
    }

    "un texto propio nunca está reservado, aunque lleve el UNKNOWN con que se importa" {
        val content = Fixtures.overview(
            text = Fixtures.text(isCurated = false).copy(reservedFor = ImportProvenance.UNKNOWN),
            chapters = listOf(Fixtures.chapter(null, "", listOf(Fixtures.chunk("s1", 0)))),
        ).toContent()

        content.reservation.shouldBeNull()
        content.tabs shouldBe DetailTab.entries
    }

    "la línea de progreso: el lugar del marcador, «Terminado» o, con trozos leídos detrás, lo leído en trozos" {
        val place = BookPlaceLabel("Capítulo VII", page = null, pageCount = null, percent = 38, finished = false)
        val chunks = listOf(Fixtures.chunk("s1", 0, read = true), Fixtures.chunk("s2", 1), Fixtures.chunk("s3", 2))
        val reading = Fixtures.overview(
            chapters = listOf(Fixtures.chapter(null, "", chunks)),
            chunksRead = 1,
            continueWith = chunks[1],
        )
        reading.toContent(place = place).progress shouldBe DetailProgress.At(place)

        val done = chunks.map { it.copy(read = true) }
        Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", done)), chunksRead = 3)
            .toContent(place = place.copy(percent = 100, finished = true))
            .progress shouldBe DetailProgress.Finished

        // se leyeron el 2 y el 3 saltando; seguir vuelve al 1, que está al 0 % del libro
        val skipped = listOf(chunks[0].copy(read = false), chunks[1].copy(read = true), chunks[2].copy(read = true))
        val jumped = Fixtures.overview(
            chapters = listOf(Fixtures.chapter(null, "", skipped)),
            chunksRead = 2,
            continueWith = skipped[0],
        )
        withClue("P1: «Vas por el 0 %» con dos de tres trozos leídos se leería como avance") {
            jumped.toContent(place = place.copy(percent = 0)).progress shouldBe DetailProgress.Chunks(read = 2, of = 3)
        }
    }

    "sin ninguna lectura, en un curado o sin trozos no hay línea de progreso" {
        val chunks = listOf(Fixtures.chunk("s1", 0), Fixtures.chunk("s2", 1))
        val place = BookPlaceLabel("", page = null, pageCount = null, percent = 0, finished = false)
        val fresh = Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", chunks)), continueWith = chunks[0])

        fresh.toContent(place = place).progress.shouldBeNull()
        withClue("la primera lectura de un curado es una medida y no un avance") {
            val curated = fresh.copy(text = Fixtures.text(isCurated = true), chunksRead = 1)
            curated.toContent(place = place).progress.shouldBeNull()
        }
        Fixtures.overview(chapters = emptyList()).toContent(place = place).progress.shouldBeNull()
    }

    "un texto leído entero antes de los trozos lo dice en la línea de progreso, y no cuenta como terminado" {
        val overview = Fixtures.overview(
            chapters = listOf(Fixtures.chapter("c1", "1. Primero", listOf(Fixtures.chunk("s1", 0)))),
            readWholeBeforeChunks = true,
        )

        val content = overview.toContent(place = BookPlaceLabel("1. Primero", null, null, 0, finished = false))

        content.progress shouldBe DetailProgress.ReadBeforeChunks
        content.header.readWholeBeforeChunks shouldBe true
        content.finished shouldBe false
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

        withClue("la palabra 700 de 1.000 está en la tercera página, que empieza en la 600") {
            progressOf(pdf).toContent().progress shouldBe DetailProgress.At(
                BookPlaceLabel("2. Lo que se sabe", page = 3, pageCount = 4, percent = 70, finished = false),
            )
        }
    }

    "la cabecera: la portada con el pie «autor · serie», la serie con su número y de dónde salió el texto" {
        val text = Fixtures.text(source = TextSource.EPUB, genreAssignedBy = AssignedBy.HEURISTIC)
            .copy(series = "Episodios nacionales", seriesIndex = 1.0)
        val header = Fixtures.overview(text = text, chapters = emptyList())
            .toContent(coverPath = "covers/t1.jpg")
            .header

        header.cover.caption shouldBe "Ana Beltrán · Episodios nacionales"
        header.cover.imagePath shouldBe "covers/t1.jpg"
        header.series shouldBe SeriesLabel("Episodios nacionales", 1.0)
        header.source shouldBe R.string.library_source_epub
        header.genreByUser shouldBe false

        val bare = Fixtures.overview(text = Fixtures.text(author = null), chapters = emptyList()).toContent().header
        withClue("sin autor ni serie, la portada no lleva pie") { bare.cover.caption.shouldBeNull() }
        bare.series.shouldBeNull()
    }

    "un texto de la fase 1 no tiene trozos: hay que trocearlo antes de leer" {
        val content = Fixtures.overview(chapters = emptyList()).toContent()

        content.needsSegments shouldBe true
        content.chapters.shouldBeEmpty()
        content.finished shouldBe false
    }

    "la calidad de la extracción solo se dice cuando baja del umbral (docs/05 §7)" {
        fun contentOf(quality: Double) =
            Fixtures.overview(text = Fixtures.text(extractionQuality = quality), chapters = emptyList()).toContent()
        val avisa = contentOf(0.61)
        val calla = contentOf(0.93)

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
        ).toContent(presentation = LibraryPresentation(qualityWarnBelow = 0.95))

        content.header.lowQualityPercent shouldBe 93
    }

    "un texto del corpus curado no se quita de la biblioteca" {
        val curado = Fixtures.overview(text = Fixtures.text(isCurated = true), chapters = emptyList())
        val propio = Fixtures.overview(text = Fixtures.text(isCurated = false), chapters = emptyList())

        curado.toContent().header.removable shouldBe false
        propio.toContent().header.removable shouldBe true
    }

    "las notas al pie y la bibliografía apartadas se cuentan, no se leen (docs/10 §63b, §64b)" {
        val content = Fixtures.overview(chapters = emptyList(), noteCount = 7, bibliographyCount = 34).toContent()

        content.noteCount shouldBe 7
        content.bibliographyCount shouldBe 34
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

        val rows = overview.toContent(readings = readings, zone = ZoneId.of("Europe/Madrid")).readings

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
            overview.toContent(readings = listOf(reading)).readings.single().comprehension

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

        overview.toContent(readings = listOf(continued)).readings.single().finished shouldBe true
    }

    "sin ninguna lectura se empieza a leer; con un trozo leído o una lectura empezada, se sigue" {
        val chunks = listOf(Fixtures.chunk("s1", 0), Fixtures.chunk("s2", 1))
        val fresh = Fixtures.overview(chapters = listOf(Fixtures.chapter(null, "", chunks)), continueWith = chunks[0])
        val started = reading("a", 0, "s1", SessionPlanKind.READING, 1, ReadingMode.RSVP, completed = false)

        fresh.toContent().anyReading shouldBe false
        fresh.toContent(readings = listOf(started)).anyReading shouldBe true
        withClue("con las lecturas sin poder leerse, el trozo leído basta") {
            fresh.copy(chunksRead = 1).toContent().anyReading shouldBe true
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
