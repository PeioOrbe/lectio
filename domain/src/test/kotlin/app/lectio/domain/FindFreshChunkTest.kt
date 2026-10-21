package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.domain.ShelfBooks.chunkId
import app.lectio.domain.ShelfBooks.fragment
import app.lectio.domain.ShelfBooks.overview
import app.lectio.domain.TestRecords.session
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

/**
 * Qué trozo propone «Medir» (fase 11, G669): el primero sin leer y sin ninguna palabra leída, de cualquier
 * sesión y modo —las páginas incluidas—, desde el de «Seguir leyendo» hacia delante y, si detrás no queda
 * ninguno, desde el principio.
 */
class FindFreshChunkTest : StringSpec({

    /** Un trozo del libro «b» con una palabra leída: un fragmento de una sesión de [mode] que llegó a la 40. */
    suspend fun FakeSessionRepository.started(
        position: Int,
        mode: ReadingMode = ReadingMode.RSVP,
    ) {
        val reading = session("s$position", "b", chunkId(position), 1_000L * position, completed = false)
            .copy(mode = mode)
        create(reading)
        val block = fragment("f$position", reading.id, 2_000L * position, endWord = 40)
        saveBlock(reading, block, emptyList(), emptyList(), emptyList())
    }

    fun ids(choice: MeasureChoice) = choice.fresh?.segment?.id to choice.startedMarker?.segment?.id

    "el del marcador sin ninguna palabra leída es el que se mide" {
        runTest {
            val choice = FindFreshChunk(FakeSessionRepository())(overview(plainChunks = 4, read = setOf(0), marker = 1))
            ids(choice) shouldBe (chunkId(1) to null)
        }
    }

    "el del marcador empezado en páginas no se mide: el siguiente sin leer y sin palabras, y se dice cuál era" {
        runTest {
            val sessions = FakeSessionRepository()
            sessions.started(1, ReadingMode.COMFORT)
            sessions.started(3)
            val book = overview(plainChunks = 5, read = setOf(0, 2), marker = 1)

            ids(FindFreshChunk(sessions)(book)) shouldBe (chunkId(4) to chunkId(1))
        }
    }

    "sin ninguno detrás, el primero sin leer ni empezar desde el principio" {
        runTest {
            val sessions = FakeSessionRepository()
            sessions.started(0)
            sessions.started(3)
            val book = overview(plainChunks = 4, read = setOf(2), marker = 3)

            ids(FindFreshChunk(sessions)(book)) shouldBe (chunkId(1) to chunkId(3))
        }
    }

    "todos los sin leer empezados: no hay qué medir; terminado, ni eso ni marcador" {
        runTest {
            val sessions = FakeSessionRepository()
            sessions.started(1)
            sessions.started(2)

            ids(FindFreshChunk(sessions)(overview(plainChunks = 3, read = setOf(0), marker = 1))) shouldBe
                (null to chunkId(1))
            FindFreshChunk(sessions)(overview(plainChunks = 3, read = setOf(0, 1, 2))).let {
                it.fresh.shouldBeNull()
                it.startedMarker.shouldBeNull()
            }
        }
    }
})
