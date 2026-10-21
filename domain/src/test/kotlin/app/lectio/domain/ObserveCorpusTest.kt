package app.lectio.domain

import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.session
import app.lectio.domain.TestRecords.text
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * La pestaña «Corpus» (fase 11, G647) y las reservas que la biblioteca no deja leer (G668): solo curados,
 * su estado, y la comprensión de su **primera** lectura solo si fue ella la que dejó el trozo leído.
 */
class ObserveCorpusTest : StringSpec({

    "solo los curados, por género y título, con su estado y su reserva; sin pedir lecturas de uno sin empezar" {
        runTest {
            val world = World()
            world.curated("zeta", "Zeta", TextGenre.NARRATIVA_SENCILLA)
            world.curated("alamo", "Álamo", TextGenre.NARRATIVA_SENCILLA)
            world.curated("beta", "Beta", TextGenre.DIVULGACION)
            world.curated("alfa", "Alfa", TextGenre.DIVULGACION, reservedFor = CorpusReservation.BASELINE.name)
            world.own("propio")
            world.read("s1", "alamo", atMillis = 1_000, completed = true, comprehension = 0.83)
            world.read("s2", "beta", atMillis = 2_000, completed = false, comprehension = null)
            world.read("s3", "propio", atMillis = 3_000, completed = true, comprehension = null)

            val corpus = world.corpus()

            corpus.map { it.text.id } shouldContainExactly listOf("alamo", "zeta", "alfa", "beta")
            corpus.map { it.state } shouldContainExactly
                listOf(CorpusState.READ, CorpusState.UNREAD, CorpusState.UNREAD, CorpusState.STARTED)
            corpus.map { it.reservation } shouldContainExactly listOf(null, null, ReadingReservation.BASELINE, null)
            withClue("las lecturas solo se piden para los empezados: uno sin leer no tiene ninguna") {
                world.counting.asked shouldContainExactlyInAnyOrder listOf("alamo", "beta")
            }
        }
    }

    "la cifra es la de la primera lectura si fue ella la que lo dejó leído, aunque después se releyera" {
        runTest {
            val world = World()
            listOf("medido", "sin-medir", "abandonado").forEach { world.curated(it, it, TextGenre.DIVULGACION) }
            world.read("m1", "medido", atMillis = 1_000, completed = true, comprehension = 0.83)
            world.read("m2", "medido", atMillis = 5_000, completed = true, comprehension = 1.0)
            world.read("n1", "sin-medir", atMillis = 1_000, completed = true, comprehension = null)
            world.read("n2", "sin-medir", atMillis = 2_000, completed = true, comprehension = 0.9)
            world.read("a1", "abandonado", atMillis = 1_000, completed = false, comprehension = null)
            world.read("a2", "abandonado", atMillis = 2_000, completed = true, comprehension = 0.9)

            val corpus = world.corpus().associateBy { it.text.id }

            corpus.values.map { it.state }.toSet() shouldBe setOf(CorpusState.READ)
            corpus.getValue("medido").first.shouldNotBeNull().let {
                it.step.sessionId shouldBe "m1"
                it.step.comprehension shouldBe 0.83
            }
            withClue("la primera lo terminó sin medirse: «leído · sin medir», no la cifra de la relectura") {
                corpus.getValue("sin-medir").first.shouldNotBeNull().step.comprehension.shouldBeNull()
            }
            withClue("la primera se abandonó: la que lo terminó ya leía con ventaja y no es la primera") {
                corpus.getValue("abandonado").first.shouldBeNull()
            }
        }
    }

    "solo un curado está reservado: un propio con UNKNOWN no, un curado con UNKNOWN, BASELINE o TRANSFER sí" {
        fun reservation(
            curated: Boolean,
            reservedFor: String,
        ) = text("t", curated = curated).copy(reservedFor = reservedFor).readingReservation

        reservation(curated = false, ImportProvenance.UNKNOWN).shouldBeNull()
        reservation(curated = false, CorpusReservation.BASELINE.name).shouldBeNull()
        reservation(curated = true, ImportProvenance.UNKNOWN) shouldBe ReadingReservation.UNKNOWN
        reservation(curated = true, CorpusReservation.BASELINE.name) shouldBe ReadingReservation.BASELINE
        reservation(curated = true, CorpusReservation.TRANSFER.name) shouldBe ReadingReservation.TRANSFER
        reservation(curated = true, ImportProvenance.NO_RESERVATION).shouldBeNull()
    }
}) {
    /** La biblioteca, las sesiones y las preguntas en memoria; cada texto, con un solo trozo `<id>k0`. */
    private class World {
        private val questions = FakeQuestionRepository()
        private val sessions = FakeSessionRepository(questions = questions)
        private val texts = FakeTextRepository(sessions)
        val counting = CountingReadings(sessions)

        fun curated(
            id: String,
            title: String,
            genre: TextGenre,
            reservedFor: String = ImportProvenance.NO_RESERVATION,
        ) = put(text(id, title = title, genre = genre, curated = true).copy(reservedFor = reservedFor))

        fun own(id: String) = put(text(id))

        private fun put(record: TextRecord) =
            texts.put(record, "x", listOf(segment("${record.id}k0", record.id, SegmentKind.CHUNK, 0, 0, 1)))

        /** Una lectura libre del trozo de [textId], ya cerrada. */
        suspend fun read(
            sessionId: String,
            textId: String,
            atMillis: Long,
            completed: Boolean,
            comprehension: Double?,
        ) = sessions.create(
            session(sessionId, textId, "${textId}k0", atMillis, completed).copy(comprehension = comprehension),
        )

        suspend fun corpus(): List<CorpusEntry> {
            val entries = ObserveLibrary(texts, sessions)().first()
            return ObserveCorpus(ObserveTextReadings(counting, questions))(entries).first()
        }
    }
}
