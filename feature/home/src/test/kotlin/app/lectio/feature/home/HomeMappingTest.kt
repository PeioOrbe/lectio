package app.lectio.feature.home

import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.BookPlace
import app.lectio.domain.BookProgress
import app.lectio.domain.LibraryEntry
import app.lectio.domain.readPastSuggestion
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Lo que el inicio decide enseñar (docs/07 §8, docs/10 §70d y §103d; de corrido, fase 9; la tarjeta de seguir con
 * su portada y solo de libros propios, G658).
 */
class HomeMappingTest : StringSpec({

    "la entrada de entrenar lleva el nivel vigente y su palanca" {
        val level = LevelTable()[3]
        HomeMapping.state(emptyList(), progress = null, resumable = null, currentLevel = level).train shouldBe
            TrainCard(level)
    }

    "sin perfil todavía, la entrada de entrenar no tiene subtítulo" {
        HomeMapping.state(emptyList(), progress = null, resumable = null).train.shouldBeNull()
    }

    "la tarjeta de retomar lleva el título del texto y las palabras leídas" {
        val entries = listOf(Samples.entry(Samples.text(id = "t", title = "Sobre la memoria")))
        val state = HomeMapping.state(entries, progress = null, resumable = OpenSession(Samples.session(textId = "t")))
        state.resume shouldBe ResumeCard(
            sessionId = "s",
            textId = "t",
            title = "Sobre la memoria",
            wordsRead = 380,
            continuous = true,
        )
    }

    "una sesión de un texto que ya no está en la biblioteca se ofrece sin título" {
        val state = HomeMapping.state(
            entries = emptyList(),
            progress = null,
            resumable = OpenSession(Samples.session("t")),
        )
        state.resume?.title.shouldBeNull()
        state.resume?.textId shouldBe "t"
    }

    "una sesión sin texto no se puede retomar desde el inicio" {
        HomeMapping.state(emptyList(), progress = null, resumable = OpenSession(Samples.session(textId = null)))
            .resume
            .shouldBeNull()
    }

    "retomar una lectura libre, sin nivel, de un texto propio sigue de corrido (fase 9)" {
        val entries = listOf(Samples.entry(Samples.text(id = "t")))
        HomeMapping.state(entries, progress = null, resumable = OpenSession(Samples.session("t")))
            .resume
            ?.continuous shouldBe true
    }

    "retomar una sesión del programa, la de un texto curado o la de un texto que ya no está no va de corrido" {
        val own = listOf(Samples.entry(Samples.text(id = "t")))
        val curated = listOf(Samples.entry(Samples.text(id = "t", curated = true)))
        val free = Samples.session("t")
        val program = free.copy(plannedBy = SessionOrigin.LEVEL_PROGRAM, levelId = 3)
        val freeWithLevel = free.copy(levelId = 3)

        fun continuousOf(
            entries: List<LibraryEntry>,
            session: SessionRecord,
        ): Boolean? = HomeMapping.state(entries, progress = null, resumable = OpenSession(session)).resume?.continuous

        withClue("una del programa: su cierre va al cuestionario (docs/07 §6)") {
            continuousOf(own, program) shouldBe false
        }
        withClue("una con nivel, aunque sea libre") {
            continuousOf(own, freeWithLevel) shouldBe false
        }
        withClue("un texto curado se lee trozo a trozo (docs/06 §2.5)") {
            continuousOf(curated, free) shouldBe false
        }
        withClue("sin el texto no se sabe si es curado: trozo a trozo") {
            continuousOf(emptyList(), free) shouldBe false
        }
    }

    "sin sesión abierta no hay tarjeta de retomar" {
        HomeMapping.state(emptyList(), progress = null, resumable = null).let {
            it.resume.shouldBeNull()
            it.resumePlan.shouldBeNull()
        }
    }

    "una sesión con plan dice qué es y el paso que toca, desde 1, y no sale como lectura de un texto" {
        val plan = Samples.session(textId = null).copy(id = "p", planKind = SessionPlanKind.FULL)
        val state = HomeMapping.state(
            emptyList(),
            progress = null,
            resumable = OpenSession(plan, PlanProgress(nextStepIndex = 4, stepCount = 11)),
        )
        state.resume.shouldBeNull()
        state.resumePlan shouldBe
            PlanResumeCard(sessionId = "p", kind = SessionPlanKind.FULL, nextStep = 5, stepCount = 11)
    }

    "una sesión con plan sin pasos pendientes se ofrece igual, sin número de paso: le faltan la fatiga y el resumen" {
        val plan = Samples.session(textId = null).copy(id = "p", planKind = SessionPlanKind.SHORT)
        HomeMapping.state(
            emptyList(),
            progress = null,
            resumable = OpenSession(plan, PlanProgress(nextStepIndex = null, stepCount = null)),
        ).resumePlan shouldBe
            PlanResumeCard(sessionId = "p", kind = SessionPlanKind.SHORT, nextStep = null, stepCount = null)
    }

    "una sesión con plan cuyo progreso no se pudo leer no se ofrece" {
        val plan = Samples.session(textId = null).copy(planKind = SessionPlanKind.FULL)
        HomeMapping.state(emptyList(), progress = null, resumable = OpenSession(plan)).let {
            it.resume.shouldBeNull()
            it.resumePlan.shouldBeNull()
        }
    }

    "seguir leyendo es el texto leído más recientemente, no el que la lista traiga primero" {
        val recent = Samples.entry(Samples.text(id = "nuevo"), lastReadAt = Instant.parse("2026-09-18T10:00:00Z"))
        val older = Samples.entry(Samples.text(id = "viejo"), lastReadAt = Instant.parse("2026-09-19T10:00:00Z"))
        HomeMapping.continueCandidate(listOf(recent, older))?.text?.id shouldBe "viejo"
    }

    "un curado empezado y sin terminar no es «seguir leyendo»: lo es el propio, aunque se leyera antes (G658)" {
        // su primera lectura ya está gastada: seguirlo lo volvería a leer desde la palabra 0 con ventaja (G669)
        val curated = Samples.entry(
            Samples.text(id = "curado", curated = true),
            chunkCount = 1,
            lastReadAt = Instant.parse("2026-09-19T12:00:00Z"),
        )
        val own = Samples.entry(Samples.text(id = "propio"), lastReadAt = Instant.parse("2026-09-18T10:00:00Z"))
        HomeMapping.continueCandidate(listOf(curated, own))?.text?.id shouldBe "propio"
        HomeMapping.continueCandidate(listOf(curated)).shouldBeNull()
    }

    "un texto importado y sin abrir no es «seguir leyendo»" {
        HomeMapping.continueCandidate(listOf(Samples.entry(lastReadAt = null))).shouldBeNull()
    }

    "un texto de la fase 1, sin trocear, no tapa al último troceado que quedó a medias" {
        val phase1 = Samples.entry(
            Samples.text(id = "pegado"),
            chunkCount = 0,
            lastReadAt = Instant.parse("2026-09-19T12:00:00Z"),
        )
        val chunked = Samples.entry(
            Samples.text(id = "importado"),
            chunkCount = 8,
            chunksRead = 3,
            lastReadAt = Instant.parse("2026-09-19T10:00:00Z"),
        )
        HomeMapping.continueCandidate(listOf(phase1, chunked))?.text?.id shouldBe "importado"
    }

    "sin ningún texto troceado no hay nada que seguir" {
        val phase1 = Samples.entry(chunkCount = 0, lastReadAt = Instant.parse("2026-09-19T12:00:00Z"))
        HomeMapping.continueCandidate(listOf(phase1)).shouldBeNull()
    }

    "un texto terminado no se propone para seguir" {
        val finished = Samples.entry(
            chunkCount = 4,
            chunksRead = 4,
            lastReadAt = Instant.parse("2026-09-19T10:00:00Z"),
        )
        HomeMapping.continueCandidate(listOf(finished)).shouldBeNull()
    }

    "la tarjeta de seguir dice el libro, su autor y su lugar, y lleva la portada con el autor corto de pie" {
        val overview = Samples.overview(
            Samples.text(title = "Sobre la memoria", author = "Elena Ruiz Alba"),
            chunkCount = 5,
            next = 1,
            chapter = "Capítulo 3",
        )
        // sin fragmentos del trozo 2 se sigue por su palabra 0: 500 de 2.500 palabras, el 20 %, y sin mapa
        // de páginas no se dice página; la portada real es la que ya se encontró para su contentHash (G666)
        val state = HomeMapping.state(
            emptyList(),
            Samples.progress(overview),
            resumable = null,
            covers = mapOf("t" to "covers/t.jpg"),
        )
        state.continueReading shouldBe ContinueCard(
            textId = "t",
            segmentId = "k1",
            title = "Sobre la memoria",
            author = "Elena Ruiz Alba",
            chapter = "Capítulo 3",
            chunkNumber = 2,
            chunkCount = 5,
            place = BookPlaceLabel("Capítulo 3", page = null, pageCount = null, percent = 20, finished = false),
            cover = CoverUi("Sobre la memoria", caption = "E. Ruiz Alba", imagePath = "covers/t.jpg"),
        )
    }

    "el lugar de un texto propio lleva capítulo, página y porcentaje en la palabra del marcador" {
        // un PDF de cinco páginas, una cada 500 palabras; se leyeron 200 palabras del trozo 3 (la última,
        // la 199): el marcador es la palabra 1.200 de 2.500, en la tercera página, el 48 %
        val overview = Samples.overview(Samples.paged(pages = 5), chunkCount = 5, next = 2, chapter = "La memoria")
        val card = HomeMapping.state(emptyList(), Samples.progress(overview, lastWord = 199), resumable = null)
            .continueReading
            .shouldNotBeNull()

        card.place shouldBe BookPlaceLabel("La memoria", page = 3, pageCount = 5, percent = 48, finished = false)
    }

    "con trozos leídos detrás del marcador, la tarjeta dice los trozos leídos y no el lugar, como la ficha (G643)" {
        // se leyó saltando: el 1, el 3 y el 4 de cinco, y la regla de seguir volvió al primero sin leer, el 2. Su
        // lugar —el 20 % del libro— sería una posición y no lo leído (P1): la ficha y la lista dicen «3 de 5 trozos»
        val overview = Samples.overview(chunkCount = 5, next = 1, chapter = "Capítulo 3", readPast = setOf(2, 3))
        val card = HomeMapping.state(emptyList(), Samples.progress(overview), resumable = null)
            .continueReading
            .shouldNotBeNull()

        withClue("la misma regla de :domain que leen la ficha y la lista") {
            overview.readPastSuggestion shouldBe true
        }
        card.readSoFar shouldBe ReadSoFar.Chunks(read = 3, of = 5)
        withClue("la tarjeta sigue llevando al marcador, que es adonde aterrizan los dos botones") {
            card.segmentId shouldBe "k1"
        }
    }

    "un texto leído entero antes de los trozos y sin ninguno leído lo dice, como la ficha (G643)" {
        val overview = Samples.overview(chunkCount = 5, next = 0).copy(readWholeBeforeChunks = true)
        HomeMapping.state(emptyList(), Samples.progress(overview), resumable = null)
            .continueReading
            ?.readSoFar shouldBe ReadSoFar.BeforeChunks
    }

    "leyendo en orden, la tarjeta dice el lugar del marcador y no los trozos" {
        val overview = Samples.overview(chunkCount = 5, next = 2, chapter = "Capítulo 3")
        HomeMapping.state(emptyList(), Samples.progress(overview), resumable = null)
            .continueReading
            .shouldNotBeNull()
            .readSoFar
            .shouldBeNull()
    }

    "la ficha de un curado no da tarjeta de seguir aunque tenga un trozo que proponer (G658)" {
        val overview = Samples.overview(Samples.text(curated = true), chunkCount = 5, next = 1, chapter = "Capítulo 3")
        HomeMapping.state(emptyList(), Samples.progress(overview), resumable = null).continueReading.shouldBeNull()
    }

    "si hay tarjeta de seguir, su lugar nunca dice «terminado»: queda algún trozo sin leer (H13)" {
        // `BookContext.placeAt` al final del último trozo da «terminado» y 100 % aunque falte un trozo de
        // antes; el libro está terminado cuando lo están todos sus trozos, la regla del resumen de la tanda
        val overview = Samples.overview(chunkCount = 5, next = 4)
        val atTheEnd = BookPlace(chapterLabel = "", page = null, pageCount = null, percent = 100, finished = true)
        val progress = BookProgress(overview, position = Samples.progress(overview).position, place = atTheEnd)

        HomeMapping.state(emptyList(), progress, resumable = null).continueReading?.place?.finished shouldBe false
    }

    "un texto sin títulos deja el capítulo vacío y la pantalla enseña solo el trozo" {
        HomeMapping.state(emptyList(), Samples.progress(Samples.overview(chunkCount = 12, next = 0)), resumable = null)
            .continueReading
            ?.chapter shouldBe ""
    }

    "sin trozo que proponer no hay tarjeta de seguir" {
        val nothingToSuggest = Samples.progress(Samples.overview(chunkCount = 5, next = null))
        HomeMapping.state(emptyList(), nothingToSuggest, resumable = null)
            .continueReading
            .shouldBeNull()
    }

    "el inicio enseña tres textos, en el orden de la biblioteca" {
        val entries = listOf("a", "b", "c", "d").map { Samples.entry(Samples.text(id = it, title = it.uppercase())) }
        val state = HomeMapping.state(entries, progress = null, resumable = null)
        state.recent.map { it.textId } shouldContainExactly listOf("a", "b", "c")
        state.empty shouldBe false
    }

    "sin ningún texto el inicio está vacío y lo dice" {
        val state = HomeMapping.state(emptyList(), progress = null, resumable = null)
        state.empty shouldBe true
        state.loading shouldBe false
    }

    "un autor en blanco no se enseña, tampoco al pie de la portada" {
        val entries = listOf(Samples.entry(Samples.text(author = "   ")))
        val recent = HomeMapping.state(entries, progress = null, resumable = null).recent.single()
        recent.author.shouldBeNull()
        recent.cover.caption.shouldBeNull()
    }
})
