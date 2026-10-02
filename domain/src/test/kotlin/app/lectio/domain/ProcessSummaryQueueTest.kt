package app.lectio.domain

import app.lectio.core.model.QualityTier
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus.DONE
import app.lectio.core.model.SummaryStatus.FAILED
import app.lectio.core.model.SummaryStatus.PENDING
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.qgen.api.BookQuestionMarks
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.DigestPart
import app.lectio.qgen.api.DigestRequest
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.ModelOutcome
import app.lectio.qgen.api.RemoteModelTarget
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Una pasada de la cola del modelo del PC (`ProcessSummaryQueue`, fase 9, docs/10 §145–§148b): el orden
 * de las unidades, lo que se envía por cada una, lo que se guarda de cada respuesta, qué gasta intentos y
 * qué no, y la regla 4 —ninguna llamada con alguien presentando, y la que está en curso se cancela—.
 */
@OptIn(ExperimentalTime::class)
class ProcessSummaryQueueTest : StringSpec({

    /** El libro entero, de principio a fin: cuatro trozos, dos capítulos y el libro, todos DONE. */
    suspend fun wholeBook(): SummaryQueueRig {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0, 1, 2, 3)
        rig.model.reply(
            SummaryBook.done("resumen k0"),
            SummaryBook.done("resumen k1"),
            SummaryBook.done("resumen k2"),
            SummaryBook.done("resumen k3"),
            SummaryBook.done("resumen c0"),
            SummaryBook.done("resumen c1"),
            SummaryBook.done("resumen del libro"),
        )
        rig.run() shouldBe QueuePass(processed = 7, stop = QueueStop.EMPTY)
        return rig
    }

    "orden: los trozos con el resumen de los anteriores de su capítulo, después los capítulos y el libro" {
        val rig = wholeBook()

        rig.model.requests.map { request ->
            when (request) {
                is ChunkDigestRequest -> "$CHUNK ${request.segmentHash}"
                is DigestRequest -> "${request.level} ${request.segmentHash}"
                else -> error("petición desconocida: $request")
            }
        } shouldContainExactly listOf(
            "CHUNK hash-faro-k0",
            "CHUNK hash-faro-k1",
            "CHUNK hash-faro-k2",
            "CHUNK hash-faro-k3",
            "CHAPTER hash-faro-c0",
            "CHAPTER hash-faro-c1",
            "BOOK hash-faro",
        )
        val chunks = rig.model.chunkRequests
        chunks.map { it.previousSummaries } shouldContainExactly
            listOf(emptyList<String>(), listOf("resumen k0"), emptyList(), listOf("resumen k2"))
        chunks.map { it.chapterLabel } shouldContainExactly listOf("Uno", "Uno", "Dos", "Dos")
        chunks.forEach {
            it.language shouldBe "es"
            it.attempt shouldBe 0
        }
        rig.model.targets.distinct() shouldContainExactly
            listOf(RemoteModelTarget("http://192.168.1.20:${RemoteEndpoint.OLLAMA_PORT}", "qwen3.5:9b"))
    }

    "el cuerpo de un trozo va sin recortar: los offsets de la evidencia son sobre ese texto exacto" {
        val rig = wholeBook()

        rig.model.chunkRequests.map { it.body } shouldContainExactly SummaryBook.bodies
        rig.model.chunkRequests.first().body shouldStartWith "  El faro"
    }

    "un capítulo y el libro solo llevan resúmenes: ningún fragmento del cuerpo del texto va en su petición" {
        val rig = wholeBook()
        val (first, second, book) = rig.model.digestRequests

        first.parts shouldContainExactly
            listOf(DigestPart("Parte 1", "resumen k0"), DigestPart("Parte 2", "resumen k1"))
        first.chapterLabel shouldBe "Uno"
        second.parts shouldContainExactly
            listOf(DigestPart("Parte 1", "resumen k2"), DigestPart("Parte 2", "resumen k3"))
        second.chapterLabel shouldBe "Dos"
        book.parts shouldContainExactly listOf(DigestPart("Uno", "resumen c0"), DigestPart("Dos", "resumen c1"))
        book.chapterLabel shouldBe ""
        book.bookTitle shouldBe "Diario del faro"
        rig.model.digestRequests.forEach { request ->
            BODY_WORDS.forEach { word -> request.toString() shouldNotContain word }
        }
    }

    "en Done el conjunto se guarda como del libro —REMOTE_LLM, calidad B, sin variante, con la marca del nivel—" {
        val rig = wholeBook()
        val expected = listOf(
            Triple("faro/CHUNK/0", "faro-k0", "hash-faro-k0"),
            Triple("faro/CHAPTER/1", "faro-c1", "hash-faro-c1"),
            Triple("faro/BOOK/0", null, SummaryBook.text.contentHash),
        )

        expected.forEach { (rowId, segmentId, hash) ->
            withClue(rowId) {
                val row = rig.summaries.row(rowId).shouldNotBeNull()
                row.status shouldBe DONE
                row.model shouldBe "qwen3.5:9b-q4_K_M"
                row.promptVersion shouldBe "ollama-p1"
                row.completedAt shouldBe SummaryBook.NOW
                row.lastError.shouldBeNull()
                val stored = rig.questions.load(row.questionSetId.shouldNotBeNull()).shouldNotBeNull()
                stored.set.generatorId shouldBe GeneratorIds.REMOTE_LLM
                stored.set.qualityTier shouldBe QualityTier.B
                stored.set.variant.shouldBeNull()
                stored.set.generatorVersion shouldBe
                    BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b-q4_K_M", row.level, SummaryBook.ID)
                BookQuestionMarks.levelOf(stored.set.generatorVersion) shouldBe row.level
                stored.set.segmentId shouldBe segmentId
                stored.set.segmentHash shouldBe hash
                stored.questions shouldHaveSize 1
            }
        }
        rig.summaries.all.forEach { it.status shouldBe DONE }
    }

    "un Done sin preguntas deja la fila DONE sin conjunto y con los motivos del descarte" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0)
        rig.model.reply(
            SummaryBook.done(
                "resumen k0",
                questions = emptyList(),
                discarded = mapOf("QUOTE_NOT_FOUND" to 2, "KEY_MISMATCH" to 1),
            ),
        )

        rig.run() shouldBe QueuePass(1, QueueStop.EMPTY)
        val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        row.status shouldBe DONE
        row.summary shouldBe "resumen k0"
        row.questionSetId.shouldBeNull()
        row.lastError shouldBe "NO_QUESTIONS: KEY_MISMATCH=1, QUOTE_NOT_FOUND=2"
        rig.questions.setsFor("hash-faro-k0").shouldBeEmpty()
    }

    "Unreachable sin conectar no gasta intento, escribe el motivo y corta la pasada sin más llamadas" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0, 1)
        rig.summaries.put(SummaryBook.row(CHUNK, 0, textId = "rio"))
        SummaryBook.putInto(rig.texts, TestRecords.text("rio"))
        rig.model.reply(ModelOutcome.Unreachable("CONNECTION_REFUSED", reachedServer = false))

        rig.run() shouldBe QueuePass(1, QueueStop.UNREACHABLE)
        withClue("con el PC apagado ningún otro texto iría mejor: ni una llamada más") {
            rig.model.requests shouldHaveSize 1
        }
        val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        row.status shouldBe PENDING
        row.attempts shouldBe 0
        row.lastError shouldBe "UNREACHABLE: CONNECTION_REFUSED"
        row.lastAttemptAt shouldBe SummaryBook.NOW
        rig.summaries.row("faro/CHUNK/1") shouldBe SummaryBook.row(CHUNK, 1)
        rig.summaries.row("rio/CHUNK/0") shouldBe SummaryBook.row(CHUNK, 0, textId = "rio")
    }

    "R1: el PC contestó con un error: SERVER_ERROR sin gastar intento, salta ese texto y sigue con los demás" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0, 1)
        SummaryBook.putInto(rig.texts, TestRecords.text("rio"))
        rig.summaries.put(SummaryBook.row(CHUNK, 0, textId = "rio"))
        rig.model.reply(
            ModelOutcome.Unreachable("HTTP 500", reachedServer = true),
            SummaryBook.done("resumen del río"),
        )

        withClue("la pasada acaba sin nada más que pedir, pero dejó atrás un texto: se reintenta") {
            rig.run() shouldBe QueuePass(2, QueueStop.SERVER_ERROR)
        }
        rig.model.chunkRequests.map { it.segmentHash } shouldContainExactly listOf("hash-faro-k0", "hash-rio-k0")
        val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        row.status shouldBe PENDING
        row.attempts shouldBe 0
        row.lastError shouldBe "SERVER_ERROR: HTTP 500"
        row.lastAttemptAt shouldBe SummaryBook.NOW
        withClue("el resto de ese texto no se pide en esta pasada: el trozo 1 necesita el resumen del 0") {
            rig.summaries.row("faro/CHUNK/1") shouldBe SummaryBook.row(CHUNK, 1)
        }
        rig.summaries.row("rio/CHUNK/0")?.status shouldBe DONE
    }

    "R1: un plazo de lectura agotado tras conectar es del servidor, no de la red: sigue con los demás" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0)
        SummaryBook.putInto(rig.texts, TestRecords.text("rio"))
        rig.summaries.put(SummaryBook.row(CHUNK, 0, textId = "rio"))
        rig.model.reply(ModelOutcome.Unreachable("TIMEOUT", reachedServer = true), SummaryBook.done("resumen"))

        rig.run().stop shouldBe QueueStop.SERVER_ERROR
        rig.summaries.row("faro/CHUNK/0")?.lastError shouldBe "SERVER_ERROR: TIMEOUT"
        rig.summaries.row("rio/CHUNK/0")?.status shouldBe DONE
    }

    "R1: en la pasada siguiente, el texto que acabó en SERVER_ERROR va detrás aunque espere desde antes" {
        val rig = SummaryQueueRig()
        val failedBefore = SummaryBook.NOW.minusSeconds(600)
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, lastError = "SERVER_ERROR: HTTP 500", lastAttemptAt = failedBefore),
        )
        SummaryBook.putInto(rig.texts, TestRecords.text("rio"))
        rig.summaries.put(SummaryBook.row(CHUNK, 0, textId = "rio").copy(enqueuedAt = SummaryBook.NOW))
        rig.model.reply(SummaryBook.done("resumen del río"), SummaryBook.done("resumen k0"))

        rig.run() shouldBe QueuePass(2, QueueStop.EMPTY)
        rig.model.chunkRequests.map { it.segmentHash } shouldContainExactly listOf("hash-rio-k0", "hash-faro-k0")
        withClue("relegar no toca la fila: se pide con sus intentos de siempre") {
            rig.model.chunkRequests.last().attempt shouldBe 0
        }
    }

    "R1: ServerIncompatible no gasta intento, escribe su motivo y para sin más llamadas" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0, 1)
        rig.model.reply(ModelOutcome.ServerIncompatible("HTTP 401"))

        rig.run() shouldBe QueuePass(1, QueueStop.SERVER_INCOMPATIBLE)
        rig.model.requests shouldHaveSize 1
        val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        row.status shouldBe PENDING
        row.attempts shouldBe 0
        row.lastError shouldBe "SERVER_INCOMPATIBLE: HTTP 401"
        row.lastAttemptAt shouldBe SummaryBook.NOW
    }

    "tres Unusable dejan la fila FAILED con 3 intentos, cada petición con su intento, y el capítulo sale igual" {
        val rig = SummaryQueueRig()
        rig.summaries.put(SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT))
        rig.pendingChunks(1)
        rig.model.reply(
            ModelOutcome.Unusable("json roto"),
            ModelOutcome.Unusable("json roto"),
            ModelOutcome.Unusable("json roto"),
            SummaryBook.done("resumen c0"),
        )

        rig.run() shouldBe QueuePass(4, QueueStop.EMPTY)
        rig.model.chunkRequests.map { it.attempt } shouldContainExactly listOf(0, 1, 2)
        val failed = rig.summaries.row("faro/CHUNK/1").shouldNotBeNull()
        failed.status shouldBe FAILED
        failed.attempts shouldBe ProcessSummaryQueue.MAX_ATTEMPTS
        failed.lastError shouldBe "UNUSABLE: json roto"
        withClue("el capítulo se resume con el trozo que sí terminó") {
            rig.model.digestRequests.single().parts shouldContainExactly
                listOf(DigestPart("Parte 1", "resumen de CHUNK 0"))
            rig.summaries.row("faro/CHAPTER/0")?.status shouldBe DONE
        }
    }

    "TooLong deja la fila FAILED en una sola llamada" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0)
        rig.model.reply(ModelOutcome.TooLong(estimatedTokens = 5_000, budgetTokens = 2_944))

        rig.run() shouldBe QueuePass(1, QueueStop.EMPTY)
        rig.model.requests shouldHaveSize 1
        val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        row.status shouldBe FAILED
        row.attempts shouldBe 1
        row.lastError shouldBe "TOO_LONG: 5000/2944"
    }

    "ModelMissing corta la pasada sin gastar intentos" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0, 1)
        rig.model.reply(ModelOutcome.ModelMissing("qwen3.5:9b"))

        rig.run() shouldBe QueuePass(1, QueueStop.MODEL_MISSING)
        rig.model.requests shouldHaveSize 1
        val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        row.status shouldBe PENDING
        row.attempts shouldBe 0
        row.lastError shouldBe "MODEL_MISSING: qwen3.5:9b"
    }

    "apagada, sin servidor, con http a Internet o sin confirmar: NOT_ALLOWED sin ninguna llamada" {
        val refused = listOf(
            "apagada" to UserPreferences(),
            "sin servidor" to UserPreferences(remoteLlmEnabled = true),
            "http a Internet" to SummaryBook.ready.copy(remoteLlmServerUrl = "http://8.8.8.8:11434").coherent(),
            "sin confirmar" to SummaryBook.notConfirmed,
        )
        refused.forEach { (why, preferences) ->
            withClue(why) {
                val rig = SummaryQueueRig(preferences)
                rig.pendingChunks(0)

                rig.run() shouldBe QueuePass(0, QueueStop.NOT_ALLOWED)
                rig.model.requests.shouldBeEmpty()
                rig.summaries.all shouldContainExactly listOf(SummaryBook.row(CHUNK, 0))
            }
        }
    }

    "si el adaptador dice NotAllowed son los ajustes, no la fila: se para sin tocarla" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0)
        rig.model.reply(ModelOutcome.NotAllowed("192.168.1.20"))

        rig.run() shouldBe QueuePass(0, QueueStop.NOT_ALLOWED)
        rig.summaries.all shouldContainExactly listOf(SummaryBook.row(CHUNK, 0))
    }

    "regla 4: con la puerta ocupada antes de empezar, cero llamadas y PRESENTING" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0)
        rig.gate.enter()

        rig.run() shouldBe QueuePass(0, QueueStop.PRESENTING)
        rig.model.requests.shouldBeEmpty()
        rig.summaries.all shouldContainExactly listOf(SummaryBook.row(CHUNK, 0))
    }

    "regla 4: si alguien empieza a presentar durante una llamada, se cancela y la fila no cambia" {
        runTest {
            val rig = SummaryQueueRig()
            rig.pendingChunks(0, 1)
            rig.model.hang()
            val before = rig.summaries.all

            val pass = async { rig.run() }
            runCurrent()
            rig.model.requests shouldHaveSize 1
            pass.isCompleted.shouldBeFalse()

            rig.gate.enter()
            runCurrent()
            pass.await() shouldBe QueuePass(0, QueueStop.PRESENTING)
            rig.model.cancelled shouldBe 1
            rig.model.requests shouldHaveSize 1
            rig.summaries.all shouldBe before
        }
    }

    "regla 4: una respuesta que vuelve con alguien presentando no se trata: ni conjunto ni fila" {
        val rig = SummaryQueueRig()
        rig.pendingChunks(0)
        rig.model.reply(SummaryBook.done("resumen k0"))
        rig.model.onCall = { rig.gate.enter() }

        rig.run() shouldBe QueuePass(0, QueueStop.PRESENTING)
        rig.summaries.all shouldContainExactly listOf(SummaryBook.row(CHUNK, 0))
        rig.questions.setsFor("hash-faro-k0").shouldBeEmpty()
    }

    "BUDGET: la pasada para entre dos unidades cuando se acaba su tiempo" {
        val time = TestTimeSource()
        val rig = SummaryQueueRig(timeSource = time)
        rig.pendingChunks(0, 1, 2)
        rig.model.onCall = { time += 4.minutes }
        rig.model.reply(SummaryBook.done("resumen k0"), SummaryBook.done("resumen k1"))

        rig.run(6.minutes) shouldBe QueuePass(2, QueueStop.BUDGET)
        rig.model.requests shouldHaveSize 2
        rig.summaries.row("faro/CHUNK/2")?.status shouldBe PENDING
    }

    "un texto quitado o que ya no existe se salta sin tocar sus filas, y los demás siguen" {
        val rig = SummaryQueueRig()
        SummaryBook.putInto(rig.texts, SummaryBook.text.copy(removedAt = SummaryBook.READ_AT))
        SummaryBook.putInto(rig.texts, TestRecords.text("rio"))
        val removed = SummaryBook.row(CHUNK, 0)
        val ghost = SummaryBook.row(CHUNK, 0, textId = "fantasma")
        rig.summaries.put(removed, ghost, SummaryBook.row(CHUNK, 0, textId = "rio"))
        rig.model.reply(SummaryBook.done("resumen del río"))

        rig.run() shouldBe QueuePass(1, QueueStop.EMPTY)
        rig.model.chunkRequests.single().segmentHash shouldBe "hash-rio-k0"
        rig.summaries.row(removed.id) shouldBe removed
        rig.summaries.row(ghost.id) shouldBe ghost
        rig.summaries.row("rio/CHUNK/0")?.status shouldBe DONE
    }

    "sin el cuerpo del texto, CONTENT_MISSING en esa fila, el texto se salta y los demás textos siguen" {
        val rig = SummaryQueueRig()
        SummaryBook.putInto(rig.texts, TestRecords.text("rio"))
        rig.texts.contents.remove(SummaryBook.ID)
        rig.pendingChunks(0, 1)
        rig.summaries.put(SummaryBook.row(CHUNK, 0, textId = "rio"))
        rig.model.reply(SummaryBook.done("resumen del río"))

        rig.run() shouldBe QueuePass(1, QueueStop.EMPTY)
        val waiting = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        waiting.status shouldBe PENDING
        waiting.attempts shouldBe 0
        waiting.lastError shouldBe "CONTENT_MISSING"
        withClue("R1: no hubo intento —no salió nada hacia el PC—, así que no hay instante de intento") {
            waiting.lastAttemptAt.shouldBeNull()
        }
        withClue("el resto del texto no se intenta en esta pasada") {
            rig.summaries.row("faro/CHUNK/1") shouldBe SummaryBook.row(CHUNK, 1)
        }
        rig.summaries.row("rio/CHUNK/0")?.status shouldBe DONE
    }

    "R1: CONTENT_MISSING deja el instante del último intento de verdad, no lo pisa" {
        val rig = SummaryQueueRig()
        rig.texts.contents.remove(SummaryBook.ID)
        val tried = SummaryBook.NOW.minusSeconds(3_600)
        rig.summaries.put(SummaryBook.row(CHUNK, 0, lastError = "UNREACHABLE: TIMEOUT", lastAttemptAt = tried))

        rig.run() shouldBe QueuePass(0, QueueStop.EMPTY)
        rig.model.requests.shouldBeEmpty()
        val waiting = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        waiting.lastError shouldBe "CONTENT_MISSING"
        waiting.lastAttemptAt shouldBe tried
    }

    "un trozo cuyo hash cambió queda FAILED con SEGMENT_CHANGED, sin llamar al PC" {
        val rig = SummaryQueueRig()
        rig.summaries.put(SummaryBook.row(CHUNK, 0).copy(segmentHash = "hash-de-otro-troceo"))

        rig.run() shouldBe QueuePass(1, QueueStop.EMPTY)
        rig.model.requests.shouldBeEmpty()
        val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
        row.status shouldBe FAILED
        row.lastError shouldBe "SEGMENT_CHANGED"
        withClue("no ha gastado ningún intento de contenido: el modelo no lo vio") { row.attempts shouldBe 0 }
    }

    "un capítulo sin ninguna parte resumida queda FAILED con NOTHING_TO_SUMMARIZE, sin llamar al PC" {
        val rig = SummaryQueueRig()
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, FAILED),
            SummaryBook.row(CHUNK, 1, FAILED),
            SummaryBook.row(CHAPTER, 0),
        )

        rig.run() shouldBe QueuePass(1, QueueStop.EMPTY)
        rig.model.requests.shouldBeEmpty()
        rig.summaries.row("faro/CHAPTER/0")?.lastError shouldBe "NOTHING_TO_SUMMARIZE"
        rig.summaries.row("faro/CHAPTER/0")?.status shouldBe FAILED
    }

    "sin nada pendiente, EMPTY sin llamar" {
        val rig = SummaryQueueRig()
        rig.summaries.put(SummaryBook.row(BOOK, 0, DONE))

        rig.run() shouldBe QueuePass(0, QueueStop.EMPTY)
        rig.model.requests.shouldBeEmpty()
    }

    "R2: mientras espera al PC la unidad está en curso; cortada la pasada, gasta un intento con TIMED_OUT" {
        runTest {
            val rig = SummaryQueueRig()
            rig.pendingChunks(0, 1)
            rig.model.hang()

            val pass = async { rig.run() }
            runCurrent()
            rig.queue.inProgress shouldBe SummaryBook.row(CHUNK, 0)

            // WorkManager para el trabajo: la llamada se cancela
            pass.cancel()
            runCurrent()
            rig.model.cancelled shouldBe 1
            withClue("la cancelación sola no toca la fila: el intento lo cobra el trabajador, y solo por tiempo") {
                rig.summaries.row("faro/CHUNK/0") shouldBe SummaryBook.row(CHUNK, 0)
                rig.queue.inProgress shouldBe SummaryBook.row(CHUNK, 0)
            }

            rig.queue.spendInterruptedUnit() shouldBe true
            val row = rig.summaries.row("faro/CHUNK/0").shouldNotBeNull()
            row.status shouldBe PENDING
            row.attempts shouldBe 1
            row.lastError shouldBe "TIMED_OUT"
            row.lastAttemptAt shouldBe SummaryBook.NOW
            withClue("se cobra una sola vez") { rig.queue.spendInterruptedUnit() shouldBe false }
            rig.queue.inProgress.shouldBeNull()
            rig.summaries.row("faro/CHUNK/1") shouldBe SummaryBook.row(CHUNK, 1)
        }
    }

    "R2: a los MAX_ATTEMPTS la unidad cortada queda FAILED y promueve su capítulo, como una respuesta inútil" {
        runTest {
            val rig = SummaryQueueRig()
            rig.summaries.put(
                SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT),
                SummaryBook.row(CHUNK, 1).copy(attempts = ProcessSummaryQueue.MAX_ATTEMPTS - 1),
            )
            rig.model.hang()
            val pass = async { rig.run() }
            runCurrent()
            pass.cancel()
            runCurrent()

            rig.queue.spendInterruptedUnit() shouldBe true
            val row = rig.summaries.row("faro/CHUNK/1").shouldNotBeNull()
            row.status shouldBe FAILED
            row.attempts shouldBe ProcessSummaryQueue.MAX_ATTEMPTS
            row.lastError shouldBe "TIMED_OUT"
            withClue("una unidad que no cabe en la ventana acaba cerrada, y su capítulo sale sin ella") {
                rig.summaries.row("faro/CHAPTER/0")?.status shouldBe PENDING
            }
        }
    }

    "R2: sin unidad en curso no hay nada que cobrar: antes de empezar, al acabar la pasada o al cortarla la puerta" {
        runTest {
            val rig = SummaryQueueRig()
            rig.pendingChunks(0, 1)
            rig.queue.spendInterruptedUnit() shouldBe false

            rig.model.reply(SummaryBook.done("resumen k0"))
            rig.model.hang()
            val pass = async { rig.run() }
            runCurrent()
            rig.gate.enter()
            runCurrent()
            pass.await() shouldBe QueuePass(1, QueueStop.PRESENTING)

            rig.queue.inProgress.shouldBeNull()
            rig.queue.spendInterruptedUnit() shouldBe false
            rig.summaries.row("faro/CHUNK/0")?.status shouldBe DONE
            rig.summaries.row("faro/CHUNK/1") shouldBe SummaryBook.row(CHUNK, 1)
        }
    }

    "R4: dos textos con un trozo idéntico tienen cada uno su conjunto, y el del primero no pasa al segundo" {
        // el mismo PDF importado dos veces con otro rango de páginas: los capítulos no afectados salen iguales,
        // con el mismo hash de trozo, y sin el texto en la versión los dos conjuntos serían el mismo
        val rig = SummaryQueueRig()
        val shared = "hash-faro-k0"
        val chunks = SummaryBook.chunksOf("copia").map { if (it.orderIndex == 0) it.copy(contentHash = shared) else it }
        rig.texts.put(TestRecords.text("copia"), SummaryBook.content, SummaryBook.chaptersOf("copia") + chunks)
        rig.pendingChunks(0)
        rig.summaries.put(SummaryBook.row(CHUNK, 0, textId = "copia").copy(segmentHash = shared))
        rig.model.reply(SummaryBook.done("resumen de la copia"), SummaryBook.done("resumen del faro"))

        rig.run() shouldBe QueuePass(2, QueueStop.EMPTY)
        rig.model.chunkRequests.map { it.segmentHash } shouldContainExactly listOf(shared, shared)
        val ofCopy = rig.summaries.row("copia/CHUNK/0")?.questionSetId.shouldNotBeNull()
        val ofFaro = rig.summaries.row("faro/CHUNK/0")?.questionSetId.shouldNotBeNull()
        ofCopy shouldNotBe ofFaro
        rig.questions.load(ofCopy)?.set?.segmentId shouldBe "copia-k0"
        withClue("el conjunto del primero sigue siendo suyo: la fila DONE no se reescribe por la puerta de al lado") {
            rig.questions.load(ofFaro)?.set?.segmentId shouldBe "faro-k0"
        }
        rig.questions.setsFor(shared) shouldHaveSize 2
    }

    "§147: un trozo encolado antes de confirmar el aviso, de un libro no leído desde entonces, no se pide" {
        // apagar la función deja las filas donde estaban, y una restauración puede traerlas (G467)
        val rig = SummaryQueueRig()
        val held = SummaryBook.row(CHUNK, 0).copy(enqueuedAt = BEFORE_ACCEPTED)
        rig.summaries.put(held)
        rig.read(0, at = BEFORE_ACCEPTED)

        rig.run() shouldBe QueuePass(processed = 0, stop = QueueStop.EMPTY)
        rig.model.requests.shouldBeEmpty()
        withClue("la retenida no se toca: ni intento, ni lastError, ni lastAttemptAt") {
            rig.summaries.row(held.id) shouldBe held
        }
        withClue("sin ninguna lectura del libro, tampoco") {
            val unread = SummaryQueueRig()
            unread.summaries.put(held)
            unread.run() shouldBe QueuePass(processed = 0, stop = QueueStop.EMPTY)
            unread.model.requests.shouldBeEmpty()
            unread.summaries.row(held.id) shouldBe held
        }
    }

    "§147: con una lectura del libro desde el instante de la confirmación, la misma fila se pide" {
        val rig = SummaryQueueRig()
        rig.summaries.put(SummaryBook.row(CHUNK, 0).copy(enqueuedAt = BEFORE_ACCEPTED))
        rig.read(0, at = BEFORE_ACCEPTED)
        rig.read(1, at = SummaryBook.ACCEPTED_AT)
        rig.model.reply(SummaryBook.done("resumen k0"))

        rig.run().stop shouldBe QueueStop.EMPTY
        rig.model.chunkRequests.map { it.segmentHash } shouldContainExactly listOf("hash-faro-k0")
        rig.summaries.row("faro/CHUNK/0")?.status shouldBe DONE
    }

    "§147: las retenidas de un libro no paran la cola de los demás ni cuentan como un error" {
        val rig = SummaryQueueRig()
        rig.summaries.put(SummaryBook.row(CHUNK, 0).copy(enqueuedAt = BEFORE_ACCEPTED))
        SummaryBook.putInto(rig.texts, TestRecords.text("rio"))
        rig.summaries.put(SummaryBook.row(CHUNK, 0, textId = "rio").copy(enqueuedAt = SummaryBook.NOW))
        rig.model.reply(SummaryBook.done("resumen del río"))

        rig.run() shouldBe QueuePass(processed = 1, stop = QueueStop.EMPTY)
        rig.model.chunkRequests.map { it.segmentHash } shouldContainExactly listOf("hash-rio-k0")
        rig.summaries.row("faro/CHUNK/0")?.status shouldBe PENDING
    }

    "R3: un capítulo encolado después del instante se pide aunque el libro no se haya vuelto a leer" {
        // lo que la puerta promueve al volver a encender la función lleva su instante de ahora y solo resúmenes
        val rig = SummaryQueueRig()
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = BEFORE_ACCEPTED).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(CHUNK, 1, DONE, lastAttemptAt = BEFORE_ACCEPTED).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(CHUNK, 2).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(CHAPTER, 0).copy(enqueuedAt = SummaryBook.NOW),
        )
        rig.read(0, 1, 2, at = BEFORE_ACCEPTED)
        rig.model.reply(SummaryBook.done("resumen c0"))

        rig.run() shouldBe QueuePass(processed = 1, stop = QueueStop.EMPTY)
        rig.model.digestRequests.map { "${it.level} ${it.segmentHash}" } shouldContainExactly
            listOf("CHAPTER hash-faro-c0")
        rig.model.chunkRequests.shouldBeEmpty()
        rig.summaries.row("faro/CHUNK/2")?.lastAttemptAt.shouldBeNull()
    }

    "READY sin instante de confirmación (ajustes de una versión sin él): lo que estaba en la cola sigue su curso" {
        val rig = SummaryQueueRig(preferences = SummaryBook.ready.copy(remoteLlmAcceptedAt = null))
        rig.summaries.put(SummaryBook.row(CHUNK, 0).copy(enqueuedAt = BEFORE_ACCEPTED))
        rig.model.reply(SummaryBook.done("resumen k0"))

        rig.run().stop shouldBe QueueStop.EMPTY
        rig.model.chunkRequests.map { it.segmentHash } shouldContainExactly listOf("hash-faro-k0")
    }

    "las cifras de la cola y los códigos que se guardan" {
        ProcessSummaryQueue.MAX_ATTEMPTS shouldBe 3
        ProcessSummaryQueue.PASS_BUDGET shouldBe 6.minutes
        ProcessSummaryQueue.noQuestionsNote(emptyMap()) shouldBe "NO_QUESTIONS"
        withClue("acaban en la fila y en el volcado: no cambian") {
            listOf(
                ProcessSummaryQueue.UNREACHABLE,
                ProcessSummaryQueue.SERVER_ERROR,
                ProcessSummaryQueue.SERVER_INCOMPATIBLE,
                ProcessSummaryQueue.MODEL_MISSING,
                ProcessSummaryQueue.TIMED_OUT,
                ProcessSummaryQueue.CONTENT_MISSING,
            ) shouldContainExactly listOf(
                "UNREACHABLE",
                "SERVER_ERROR",
                "SERVER_INCOMPATIBLE",
                "MODEL_MISSING",
                "TIMED_OUT",
                "CONTENT_MISSING",
            )
        }
        withClue("el código es lo que va antes de los primeros dos puntos, aunque el detalle traiga otros") {
            ProcessSummaryQueue.codeOf("MODEL_MISSING: qwen3.5:9b") shouldBe "MODEL_MISSING"
            ProcessSummaryQueue.codeOf("CONTENT_MISSING") shouldBe "CONTENT_MISSING"
            ProcessSummaryQueue.codeOf(null).shouldBeNull()
        }
    }
})

/** Palabras que solo están en el cuerpo del libro de [SummaryBook]: si salen en una petición, se envió texto. */
private val BODY_WORDS = listOf("guardesa", "lámpara", "construido", "amanecer", "apagado")

/** Una hora antes de confirmar el aviso de [SummaryBook.ready]: lo encolado o leído con la función apagada. */
private val BEFORE_ACCEPTED: Instant = SummaryBook.ACCEPTED_AT.minusSeconds(3_600)

/** Los puertos de [ProcessSummaryQueue] en memoria, con el libro de [SummaryBook] ya importado. */
private class SummaryQueueRig(
    preferences: UserPreferences = SummaryBook.ready,
    timeSource: TimeSource = TimeSource.Monotonic,
) {
    val sessions = FakeSessionRepository()
    val texts = FakeTextRepository(sessions)
    val summaries = FakeSummaryRepository()
    val questions = FakeQuestionRepository()
    val model = ScriptedBookQuestionModel()
    val gate = PresentationGate()
    val queue = ProcessSummaryQueue(
        summaries = summaries,
        texts = texts,
        questions = questions,
        model = model,
        settings = FakeSettingsRepository(preferences),
        gate = gate,
        clock = Clock.fixed(SummaryBook.NOW, ZoneOffset.UTC),
        sessions = sessions,
        timeSource = timeSource,
    )
    private var sessionCount = 0

    init {
        SummaryBook.putInto(texts)
    }

    /** Los trozos [indices] del libro, encolados como los deja `EnqueueBookSummaries`. */
    fun pendingChunks(vararg indices: Int) {
        summaries.put(*indices.map { SummaryBook.row(SummaryLevel.CHUNK, it) }.toTypedArray())
    }

    suspend fun run(budget: Duration = ProcessSummaryQueue.PASS_BUDGET): QueuePass = queue.run(budget)

    /** Lecturas libres terminadas de los trozos [chunks] del libro, en [at]: la última lectura del libro. */
    suspend fun read(
        vararg chunks: Int,
        at: Instant,
    ) {
        chunks.forEach { chunk ->
            sessionCount++
            val segmentId = "${SummaryBook.ID}-k$chunk"
            sessions.create(TestRecords.session("s$sessionCount", SummaryBook.ID, segmentId, at.toEpochMilli(), true))
        }
    }
}
