package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.time.Instant
import kotlinx.serialization.json.Json

/**
 * Los marcadores y los subrayados (fase 11, G594) tal como los tiene que conservar el volcado de docs/03
 * §5: los offsets del cuerpo entero, la cita tal cual —con sus tildes, sus comillas y sus saltos—, el color
 * por su nombre y, en la nota, la diferencia entre «sin nota» y una nota vacía. La semilla de los
 * `checkAll` la fija `lectio.jvm.engine` para todo el módulo.
 */
class AnnotationRecordsTest : StringSpec({
    val compact = Json
    val dump = Json { encodeDefaults = true }
    val formats = mapOf("compacto" to compact, "volcado" to dump)

    "un marcador va y vuelve por los dos formatos" {
        formats.forEach { (name, json) ->
            val encoded = json.encodeToString(BookmarkRecord.serializer(), BOOKMARK)
            withClue(name) { json.decodeFromString(BookmarkRecord.serializer(), encoded) shouldBe BOOKMARK }
        }
    }

    "un subrayado sin nota vuelve sin nota, y uno con la nota vacía vuelve con ella vacía" {
        val withoutNote = HIGHLIGHT.copy(note = null)
        val emptyNote = HIGHLIGHT.copy(note = "")
        formats.forEach { (name, json) ->
            withClue(name) {
                json.roundTrip(withoutNote).note.shouldBeNull()
                json.roundTrip(emptyNote).note shouldBe ""
            }
        }
        compact.encodeToString(HighlightRecord.serializer(), withoutNote) shouldContain "\"note\":null"
    }

    "el color viaja por su nombre, y los cuatro son los de la exportación" {
        HighlightColor.entries.map { it.name } shouldBe listOf("YELLOW", "GREEN", "BLUE", "PINK")
        HighlightColor.entries.forEach { color ->
            val highlight = HIGHLIGHT.copy(color = color)
            withClue(color) {
                compact.encodeToString(HighlightRecord.serializer(), highlight) shouldContain
                    "\"color\":\"${color.name}\""
                compact.roundTrip(highlight) shouldBe highlight
            }
        }
    }

    "una fila escrita a mano con los nombres se lee" {
        val row = """
            {"id":"h1","textId":"t1","startOffset":1200,"endOffset":1288,"quote":"—No lo sé —dijo.",
             "color":"GREEN","note":null,"createdAt":"2026-10-16T08:00:00Z","updatedAt":"2026-10-16T08:05:00Z"}
        """.trimIndent()
        val highlight = compact.decodeFromString(HighlightRecord.serializer(), row)
        highlight.color shouldBe HighlightColor.GREEN
        highlight.startOffset shouldBe 1_200
        highlight.endOffset shouldBe 1_288
        highlight.note.shouldBeNull()
    }

    "cualquier subrayado va y vuelve igual por los dos formatos" {
        checkAll(HIGHLIGHTS) { highlight ->
            formats.forEach { (name, json) -> withClue(name) { json.roundTrip(highlight) shouldBe highlight } }
        }
    }
})

private fun Json.roundTrip(highlight: HighlightRecord): HighlightRecord =
    decodeFromString(HighlightRecord.serializer(), encodeToString(HighlightRecord.serializer(), highlight))

/** Con nanosegundos: `Instant` los guarda y el volcado no puede perderlos. */
private val MARKED = Instant.parse("2026-10-16T08:00:00.123456789Z")

private val BOOKMARK = BookmarkRecord(
    id = "b1",
    textId = "t1",
    bodyOffset = 48_210,
    quote = "¿Quién anda ahí? —preguntó «el viejo» al pingüino.",
    createdAt = MARKED,
)

private val HIGHLIGHT = HighlightRecord(
    id = "h1",
    textId = "t1",
    startOffset = 48_210,
    endOffset = 48_260,
    quote = "¿Quién anda ahí?\n—preguntó «el viejo».",
    color = HighlightColor.YELLOW,
    note = "Releer: ¿es el narrador?",
    createdAt = MARKED,
    updatedAt = MARKED.plusSeconds(90),
)

/** Trozos de español realista para citas y notas, con saltos de párrafo dentro de la cita. */
private val PIECES = listOf("¿Por qué", "el niño", "«la cigüeña»", "—dijo—", "¡Ánimo!", "3,14", "año", "\n", "")

private val HIGHLIGHTS: Arb<HighlightRecord> = arbitrary { rs ->
    val random = rs.random

    fun phrase(): String = List(random.nextInt(0, 8)) { PIECES.random(random) }.joinToString(" ")

    fun instant(): Instant = Instant.ofEpochSecond(
        random.nextLong(1_700_000_000L, 1_900_000_000L),
        random.nextLong(0L, 1_000_000_000L),
    )

    val start = random.nextInt(0, 2_000_000)
    val created = instant()
    HighlightRecord(
        id = "h${random.nextInt(0, 1_000)}",
        textId = "t${random.nextInt(0, 50)}",
        startOffset = start,
        endOffset = start + random.nextInt(1, 5_000),
        quote = phrase(),
        color = HighlightColor.entries.random(random),
        note = phrase().takeIf { random.nextBoolean() },
        createdAt = created,
        updatedAt = if (random.nextBoolean()) created else instant(),
    )
}
