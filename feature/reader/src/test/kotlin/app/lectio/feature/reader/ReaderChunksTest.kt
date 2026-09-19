package app.lectio.feature.reader

import app.lectio.domain.ChunkPosition
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** Qué trozo se lee y cuál se ofrece después (docs/05 §5, docs/10 §68d y §70d). */
class ReaderChunksTest : StringSpec({

    "al retomar una sesión se lee el trozo que ella guardó, aunque la navegación pidiera otro" {
        ReaderChunks.choose(
            resuming = true,
            resumedSegmentId = "de-la-sesion",
            requested = "de-la-navegacion",
            firstChunk = { error("no se buscan trozos al retomar") },
        ) shouldBe "de-la-sesion"
    }

    "una sesión de la fase 1 no tiene trozo: se retoma sobre el texto entero" {
        ReaderChunks.choose(
            resuming = true,
            resumedSegmentId = null,
            requested = "da-igual",
            firstChunk = { error("no se buscan trozos al retomar") },
        ).shouldBeNull()
    }

    "sin sesión, el trozo que pide la navegación, y no se trocea nada" {
        ReaderChunks.choose(
            resuming = false,
            resumedSegmentId = null,
            requested = "trozo-3",
            firstChunk = { error("el trozo ya venía dado") },
        ) shouldBe "trozo-3"
    }

    "sin sesión y sin trozo pedido se lee el primero de los del texto" {
        ReaderChunks.choose(
            resuming = false,
            resumedSegmentId = null,
            requested = null,
            firstChunk = { "trozo-1" },
        ) shouldBe "trozo-1"
    }

    "un texto que no se puede trocear se lee entero, como en la fase 1" {
        ReaderChunks.choose(
            resuming = false,
            resumedSegmentId = null,
            requested = null,
            firstChunk = { null },
        ).shouldBeNull()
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
