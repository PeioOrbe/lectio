package app.lectio.feature.home

import app.lectio.core.model.SessionPlanKind
import app.lectio.engine.adaptive.LevelTable
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/** Lo que el inicio decide enseñar (docs/07 §8, docs/10 §70d y §103d). */
class HomeMappingTest : StringSpec({

    "la entrada de entrenar lleva el nivel vigente y su palanca" {
        val level = LevelTable()[3]
        HomeMapping.state(emptyList(), overview = null, resumable = null, currentLevel = level).train shouldBe
            TrainCard(level)
    }

    "sin perfil todavía, la entrada de entrenar no tiene subtítulo" {
        HomeMapping.state(emptyList(), overview = null, resumable = null).train.shouldBeNull()
    }

    "la tarjeta de retomar lleva el título del texto y las palabras leídas" {
        val entries = listOf(Samples.entry(Samples.text(id = "t", title = "Sobre la memoria")))
        val state = HomeMapping.state(entries, overview = null, resumable = OpenSession(Samples.session(textId = "t")))
        state.resume shouldBe ResumeCard(
            sessionId = "s",
            textId = "t",
            title = "Sobre la memoria",
            wordsRead = 380,
        )
    }

    "una sesión de un texto que ya no está en la biblioteca se ofrece sin título" {
        val state = HomeMapping.state(
            entries = emptyList(),
            overview = null,
            resumable = OpenSession(Samples.session("t")),
        )
        state.resume?.title.shouldBeNull()
        state.resume?.textId shouldBe "t"
    }

    "una sesión sin texto no se puede retomar desde el inicio" {
        HomeMapping.state(emptyList(), overview = null, resumable = OpenSession(Samples.session(textId = null)))
            .resume
            .shouldBeNull()
    }

    "sin sesión abierta no hay tarjeta de retomar" {
        HomeMapping.state(emptyList(), overview = null, resumable = null).let {
            it.resume.shouldBeNull()
            it.resumePlan.shouldBeNull()
        }
    }

    "una sesión con plan dice qué es y el paso que toca, desde 1, y no sale como lectura de un texto" {
        val plan = Samples.session(textId = null).copy(id = "p", planKind = SessionPlanKind.FULL)
        val state = HomeMapping.state(
            emptyList(),
            overview = null,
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
            overview = null,
            resumable = OpenSession(plan, PlanProgress(nextStepIndex = null, stepCount = null)),
        ).resumePlan shouldBe
            PlanResumeCard(sessionId = "p", kind = SessionPlanKind.SHORT, nextStep = null, stepCount = null)
    }

    "una sesión con plan cuyo progreso no se pudo leer no se ofrece" {
        val plan = Samples.session(textId = null).copy(planKind = SessionPlanKind.FULL)
        HomeMapping.state(emptyList(), overview = null, resumable = OpenSession(plan)).let {
            it.resume.shouldBeNull()
            it.resumePlan.shouldBeNull()
        }
    }

    "seguir leyendo es el texto leído más recientemente, no el que la lista traiga primero" {
        val recent = Samples.entry(Samples.text(id = "nuevo"), lastReadAt = Instant.parse("2026-09-18T10:00:00Z"))
        val older = Samples.entry(Samples.text(id = "viejo"), lastReadAt = Instant.parse("2026-09-19T10:00:00Z"))
        HomeMapping.continueCandidate(listOf(recent, older))?.text?.id shouldBe "viejo"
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

    "la tarjeta de seguir dice el capítulo y qué trozo toca" {
        val overview = Samples.overview(
            Samples.text(title = "Sobre la memoria"),
            chunkCount = 5,
            next = 1,
            chapter = "Capítulo 3",
        )
        HomeMapping.state(emptyList(), overview, resumable = null).continueReading shouldBe ContinueCard(
            textId = "t",
            segmentId = "k1",
            title = "Sobre la memoria",
            chapter = "Capítulo 3",
            chunkNumber = 2,
            chunkCount = 5,
        )
    }

    "un texto sin títulos deja el capítulo vacío y la pantalla enseña solo el trozo" {
        HomeMapping.state(emptyList(), Samples.overview(chunkCount = 12, next = 0), resumable = null)
            .continueReading
            ?.chapter shouldBe ""
    }

    "sin trozo que proponer no hay tarjeta de seguir" {
        HomeMapping.state(emptyList(), Samples.overview(chunkCount = 5, next = null), resumable = null)
            .continueReading
            .shouldBeNull()
    }

    "el inicio enseña tres textos, en el orden de la biblioteca" {
        val entries = listOf("a", "b", "c", "d").map { Samples.entry(Samples.text(id = it, title = it.uppercase())) }
        val state = HomeMapping.state(entries, overview = null, resumable = null)
        state.recent.map { it.textId } shouldContainExactly listOf("a", "b", "c")
        state.empty shouldBe false
    }

    "sin ningún texto el inicio está vacío y lo dice" {
        val state = HomeMapping.state(emptyList(), overview = null, resumable = null)
        state.empty shouldBe true
        state.loading shouldBe false
    }

    "un autor en blanco no se enseña" {
        val entries = listOf(Samples.entry(Samples.text(author = "   ")))
        HomeMapping.state(entries, overview = null, resumable = null).recent.single().author.shouldBeNull()
    }
})
