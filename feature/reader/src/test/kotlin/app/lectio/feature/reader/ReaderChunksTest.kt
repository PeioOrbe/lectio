package app.lectio.feature.reader

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.domain.ChunkPosition
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** Un trozo cualquiera del texto `t`, con lo justo para elegir: su `kind` y su orden. */
private fun chunk(
    id: String,
    order: Int,
) = TextSegmentRecord(
    id = id, textId = "t", kind = SegmentKind.CHUNK, label = "", orderIndex = order,
    charStart = order * 3_000, charEnd = (order + 1) * 3_000, contentHash = id, wordCount = 500,
    syllableCount = 1_000, difficultyScore = 0.4, genreOverride = null, hasQuestionSet = false,
)

/** Qué trozo se lee y cuál se ofrece después (docs/05 §5, docs/10 §68d y §70d). */
class ReaderChunksTest : StringSpec({

    "al retomar una sesión se lee el trozo que ella guardó, aunque la navegación pidiera otro" {
        ReaderChunks.choose(
            previous = null,
            resuming = true,
            resumedSegmentId = "de-la-sesion",
            requested = "de-la-navegacion",
            firstChunk = { error("no se buscan trozos al retomar") },
        ) shouldBe ReaderChunks.Chosen("de-la-sesion")
    }

    "una sesión de la fase 1 no tiene trozo: se retoma sobre el texto entero" {
        ReaderChunks.choose(
            previous = null,
            resuming = true,
            resumedSegmentId = null,
            requested = "da-igual",
            firstChunk = { error("no se buscan trozos al retomar") },
        ).segmentId.shouldBeNull()
    }

    "sin sesión, el trozo que pide la navegación, y no se trocea nada" {
        ReaderChunks.choose(
            previous = null,
            resuming = false,
            resumedSegmentId = null,
            requested = "trozo-3",
            firstChunk = { error("el trozo ya venía dado") },
        ) shouldBe ReaderChunks.Chosen("trozo-3")
    }

    "una sesión del programa lee el trozo que pidió el plan, también el único de un texto completo, sin trocear" {
        // docs/07 §6: PlanProgramSession pasa siempre un trozo; en los niveles 6–9, el único del texto
        ReaderChunks.choose(
            previous = null,
            resuming = false,
            resumedSegmentId = null,
            requested = "unico-del-texto",
            firstChunk = { error("el plan ya eligió el trozo: no se trocea") },
        ) shouldBe ReaderChunks.Chosen("unico-del-texto")
        withClue("reabierta por un ajuste (G12), el mismo trozo") {
            ReaderChunks.choose(
                previous = ReaderChunks.Chosen("unico-del-texto"),
                resuming = false,
                resumedSegmentId = null,
                requested = "unico-del-texto",
                firstChunk = { error("el trozo ya estaba elegido") },
            ) shouldBe ReaderChunks.Chosen("unico-del-texto")
        }
    }

    "sin sesión y sin trozo pedido se lee el primero de los del texto" {
        ReaderChunks.choose(
            previous = null,
            resuming = false,
            resumedSegmentId = null,
            requested = null,
            firstChunk = { "trozo-1" },
        ) shouldBe ReaderChunks.Chosen("trozo-1")
    }

    "un texto que no se puede trocear se lee entero, como en la fase 1" {
        ReaderChunks.choose(
            previous = null,
            resuming = false,
            resumedSegmentId = null,
            requested = null,
            firstChunk = { null },
        ).segmentId.shouldBeNull()
    }

    "volver a preparar el texto entero (G12, «leer otra vez») no lo trocea: se sigue leyendo entero" {
        ReaderChunks.choose(
            previous = ReaderChunks.Chosen(null),
            resuming = false,
            resumedSegmentId = null,
            requested = null,
            firstChunk = { error("el trozo ya estaba elegido: el texto entero") },
        ).segmentId.shouldBeNull()
    }

    "volver a preparar con un trozo elegido lee el mismo, aunque la sesión ya no esté" {
        ReaderChunks.choose(
            previous = ReaderChunks.Chosen("trozo-7"),
            resuming = false,
            resumedSegmentId = null,
            requested = "otro",
            firstChunk = { error("el trozo ya estaba elegido") },
        ) shouldBe ReaderChunks.Chosen("trozo-7")
    }

    "el primer trozo es el de orderIndex menor entre los trozos" {
        val segments = listOf(chunk("k1", order = 1), chunk("k0", order = 0), chunk("k2", order = 2))
        ReaderChunks.firstChunk(segments) shouldBe "k0"
    }

    "un capítulo no se abre como si fuera un trozo, aunque comparta el orderIndex 0" {
        val segments = listOf(
            TextSegmentRecord(
                id = "cap0", textId = "t", kind = SegmentKind.CHAPTER, label = "Capítulo 1", orderIndex = 0,
                charStart = 0, charEnd = 3_000, contentHash = "cap0", wordCount = 500, syllableCount = 1_000,
                difficultyScore = 0.4, genreOverride = null, hasQuestionSet = false,
            ),
            chunk("k0", order = 0),
        )
        ReaderChunks.firstChunk(segments) shouldBe "k0"
    }

    "un texto sin trozos no propone ninguno: se lee entero" {
        ReaderChunks.firstChunk(emptyList()).shouldBeNull()
    }

    "el siguiente trozo es el que propone la biblioteca" {
        ReaderChunks.next(currentSegmentId = "trozo-2", continueWith = "trozo-3") shouldBe "trozo-3"
    }

    "si seguir es el mismo trozo (el bloque quedó a medias) no se ofrece «siguiente»: para eso está repetir" {
        ReaderChunks.next(currentSegmentId = "trozo-2", continueWith = "trozo-2").shouldBeNull()
    }

    "con el texto terminado no hay siguiente" {
        ReaderChunks.next(currentSegmentId = "trozo-12", continueWith = null).shouldBeNull()
    }

    "leyendo el texto entero no se ofrece ningún trozo" {
        ReaderChunks.next(currentSegmentId = null, continueWith = "trozo-1").shouldBeNull()
    }

    "la posición se cuenta desde 1 y lleva el título del capítulo" {
        ReaderChunks.label(ChunkPosition(index = 1, total = 5, label = "Capítulo 3")) shouldBe
            ChunkLabel(chapter = "Capítulo 3", number = 2, of = 5)
    }

    "un texto sin títulos deja el capítulo vacío (docs/10 §65b)" {
        ReaderChunks.label(ChunkPosition(index = 0, total = 12, label = "")) shouldBe
            ChunkLabel(chapter = "", number = 1, of = 12)
    }

    "el texto entero no tiene posición" {
        ReaderChunks.label(null).shouldBeNull()
    }

    "un trozo que no aparece entre los del texto no se enseña como «trozo 0 de 5»" {
        ReaderChunks.label(ChunkPosition(index = -1, total = 5, label = "")).shouldBeNull()
    }
})
