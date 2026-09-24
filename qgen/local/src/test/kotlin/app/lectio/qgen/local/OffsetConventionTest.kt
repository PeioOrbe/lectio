package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.QuestionSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank

/**
 * La convención de `sourceCharStart`/`sourceCharEnd` del generador local: **índices del cuerpo del
 * trozo**, no del documento (`GeneratedQuestion.sourceCharStart`, docs/06 §2.2).
 *
 * Todo lo demás se prueba con un segmento que cubre el texto entero, y ahí los dos offsets coinciden:
 * el defecto que esto vigila —citar un pasaje de otro trozo al corregir— solo se ve **a partir del
 * segundo trozo**, y por eso aquí el trozo empieza pasado un preámbulo.
 */
class OffsetConventionTest : StringSpec({

    /*
     * Un documento de dos trozos: el preámbulo, que no se pregunta, y el pasaje, que sí. Ninguna
     * palabra del preámbulo está en el pasaje, así que un tramo que caiga en él se reconoce a simple
     * vista, que es justo lo que se vio en el emulador.
     */
    val preamble = "Este prologo no se pregunta y esta aqui solo para empujar el trozo hacia delante. " +
        "Habla de cosas ajenas: relojeria suiza, pastoreo trashumante y ajedrez por correspondencia. " +
        "Ninguna de sus palabras aparece en el pasaje que viene despues.\n"
    val passage = PASSAGE.trim()
    val document = preamble + passage
    val chunk = chunkSegment(document, charStart = preamble.length, charEnd = document.length)

    /** El cuerpo del trozo: lo que el generador recibe como `source` y sobre lo que valen los offsets. */
    val body = document.substring(chunk.charStart, chunk.charEnd)

    val generator = LocalHeuristicGenerator()
    val spec = QuestionSpec(seed = 20260924L)

    suspend fun cited() = generator.generate(document, chunk, spec).getOrThrow().questions
        .filter { it.sourceCharStart != null }

    "los offsets caben en el cuerpo del trozo y no en el documento" {
        val cited = cited()
        cited.size shouldBeGreaterThan 0

        cited.forEach { q ->
            val start = q.sourceCharStart!!
            val end = q.sourceCharEnd!!
            withClue("«${q.stem.take(40)}…» cita $start..$end, y el trozo tiene ${body.length} caracteres") {
                (start >= 0) shouldBe true
                (start < end) shouldBe true
                (end <= body.length) shouldBe true
            }
            withClue("el tramo no puede caer en el preámbulo, que este trozo no contiene") {
                body.substring(start, end).shouldNotBeBlank()
            }
        }
    }

    "cada tramo empieza y acaba en frontera de palabra del cuerpo del trozo" {
        // Es la comprobación exacta de la convención: los offsets salen de `Token.start`/`Token.end`
        // sobre el cuerpo del trozo, así que caen sobre sus fronteras y solo sobre las suyas. Con los
        // offsets del documento entero no caerían en ninguna.
        val tokens = tokensOf(body)
        val starts = tokens.map { it.start }.toSet()
        val ends = tokens.map { it.end }.toSet()

        cited().forEach { q ->
            withClue("«${q.stem.take(40)}…» cita ${q.sourceCharStart}..${q.sourceCharEnd}") {
                q.sourceCharStart!! shouldBeIn starts
                q.sourceCharEnd!! shouldBeIn ends
            }
        }
    }

    "en un DETAIL el tramo es exactamente la respuesta correcta" {
        // Los dos generadores de detalle (hueco y señuelo de cifra) citan el token de la respuesta,
        // así que el tramo leído del cuerpo del trozo **es** la opción correcta. Es lo que rompe en
        // cuanto los offsets se leen sobre otra cadena.
        val details = cited().filter { it.type == QuestionType.DETAIL }
        details.size shouldBeGreaterThan 0

        details.forEach { q: GeneratedQuestion ->
            withClue("«${q.stem.take(40)}…»") {
                body.substring(q.sourceCharStart!!, q.sourceCharEnd!!) shouldBe q.correct
            }
        }
    }
})

/** Un trozo que **no** es el texto entero: `[charStart, charEnd)` del documento. */
private fun chunkSegment(
    document: String,
    charStart: Int,
    charEnd: Int,
) = TextSegmentRecord(
    id = "seg-2",
    textId = "txt-1",
    kind = SegmentKind.CHUNK,
    label = "",
    orderIndex = 1,
    charStart = charStart,
    charEnd = charEnd,
    contentHash = "hash-del-trozo",
    wordCount = document.substring(charStart, charEnd).split(Regex("\\s+")).size,
    syllableCount = 0,
    difficultyScore = 50.0,
    genreOverride = null,
    hasQuestionSet = false,
)
