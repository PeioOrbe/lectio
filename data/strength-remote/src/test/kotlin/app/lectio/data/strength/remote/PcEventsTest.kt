package app.lectio.data.strength.remote

import app.lectio.domain.strength.PcEvent
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Los eventos del detector tal como los lee la tableta (`protocol.md` §3.4, G756): los cuatro ejemplos de
 * `pc/fuerza/protocol/examples` dan los tipos del motor con sus números exactos; cada campo que falta, que trae otro
 * tipo o que el motor rechaza da [PcEvent.Malformed] con su `type`, **nunca null**; lo que no es uno de los cuatro se
 * ignora, como antes; y lo que el protocolo admite —los `null` donde caben, un entero donde va un número, los campos de
 * más— no es malformado. Por el WebSocket de verdad, en orden y sin perder nada, en [OkHttpLiveChannelTest].
 */
class PcEventsTest : StringSpec({

    "los cuatro ejemplos se leen con sus números exactos, en los tipos del motor (protocol.md §5.4)" {
        pcEventOf(exampleText("analyzer.json")) shouldBe SAMPLE_ANALYZER
        pcEventOf(exampleText("rep.json")) shouldBe PcEvent.Rep(SAMPLE_REP)
        pcEventOf(exampleText("load.json")) shouldBe PcEvent.Load(SAMPLE_LOAD)
        pcEventOf(exampleText("progress.json")) shouldBe PcEvent.Progress(SAMPLE_PROGRESS_MICROS)
    }

    "un evento no es un ack ni un error, y un ack, un error o lo que manda la tableta no son un evento" {
        EVENT_EXAMPLES.forEach { example ->
            withClue(example) { pcMessageOf(exampleText(example)).shouldBeInstanceOf<PcMessage.Event>() }
        }
        listOf("ack.json", "ack-final.json", "error.json", "error-storage.json", "gap.json", "stop.json", "hello.json")
            .forEach { example -> withClue(example) { pcEventOf(exampleText(example)).shouldBeNull() } }
        withClue("un ack sigue siendo un ack, y un error, un error") {
            pcMessageOf(exampleText("ack-final.json")).shouldBeInstanceOf<PcMessage.Ack>().ack.final shouldBe true
            pcMessageOf(exampleText("error-storage.json")) shouldBe PcMessage.Error("storage")
        }
    }

    "lo que no es uno de los cuatro se ignora: otro type, sin type o algo que no es un objeto (§3.4)" {
        listOf(
            """{"type": "detector", "reps": 3}""",
            """{"type": "REP", "startMicros": 1}""",
            """{"type": 5}""",
            """{"type": null}""",
            """{"no_type": "rep"}""",
            """["rep"]""",
            "\"rep\"",
            "esto no es JSON",
            "",
        ).forEach { text -> withClue(text) { pcEventOf(text).shouldBeNull() } }
    }

    "uno de los cuatro sin ningún campo es Malformed, con su type" {
        EVENT_EXAMPLES.map { it.removeSuffix(".json") }.forEach { type ->
            pcEventOf("""{"type": "$type"}""") shouldBe PcEvent.Malformed(type)
        }
    }

    "cada campo que falta, de otro tipo o fuera de rango es Malformed con su type, nunca null (§3.4)" {
        MALFORMED.forEach { broken ->
            val text = exampleWith(broken.example, broken.key to broken.raw)
            withClue(text) { pcEventOf(text) shouldBe PcEvent.Malformed(broken.type) }
        }
    }

    "lo que el protocolo admite se lee: null donde cabe, enteros donde va un número, una lista vacía y campos de más" {
        val loose = exampleWith(
            "rep.json",
            "startMicros" to "15100000",
            "turnMicros" to "15100000",
            "exercise" to "null",
            "exerciseConfidence" to "0",
            "confidence" to "1",
            "bottomReached" to "false",
            "topReached" to "null",
            "meanConcentricVelocityCmPerS" to "null",
            "rangeOfMotionCm" to "48",
            "lado" to """{"lo": "que sea"}""",
        )
        pcEventOf(loose) shouldBe PcEvent.Rep(
            SAMPLE_REP.copy(
                startMicros = 15_100_000,
                turnMicros = 15_100_000,
                exercise = null,
                exerciseConfidence = 0.0,
                confidence = 1.0,
                bottomReached = false,
                topReached = null,
                meanConcentricVelocityCmPerS = null,
                rangeOfMotionCm = 48.0,
            ),
        )

        withClue("un lado ilegible, el otro sin discos —la barra sola—, y los pesos como enteros") {
            val bar = exampleWith("load.json", "leftKg" to "null", "rightKg" to "[]", "referenceCardVisible" to "false")
            pcEventOf(bar) shouldBe PcEvent.Load(
                SAMPLE_LOAD.copy(leftKg = null, rightKg = emptyList(), referenceCardVisible = false),
            )
            pcEventOf(exampleWith("load.json", "leftKg" to "[20, 10]", "confidence" to "1.0")) shouldBe
                PcEvent.Load(SAMPLE_LOAD.copy(confidence = 1.0))
        }
        withClue("los instantes son de 64 bits, en los dos extremos, y un exponente vale en un número") {
            pcEventOf(exampleWith("progress.json", "analyzedUpToMicros" to "9223372036854775807")) shouldBe
                PcEvent.Progress(Long.MAX_VALUE)
            pcEventOf(exampleWith("progress.json", "analyzedUpToMicros" to "-9223372036854775808")) shouldBe
                PcEvent.Progress(Long.MIN_VALUE)
            pcEventOf(exampleWith("rep.json", "meanConcentricVelocityCmPerS" to "4.15E1")) shouldBe
                PcEvent.Rep(SAMPLE_REP)
        }
        withClue("un analizador con campos de más, como cualquier mensaje") {
            pcEventOf(exampleWith("analyzer.json", "detector" to "\"pose-x\"")) shouldBe SAMPLE_ANALYZER
        }
    }
})

/** Los cuatro ejemplos del detector; cada uno se llama como su `type`. */
private val EVENT_EXAMPLES = listOf("analyzer.json", "rep.json", "load.json", "progress.json")

/** Un campo de [example] que no se entiende: falta (si [raw] es null) o trae [raw] escrito tal cual. */
private data class Broken(
    val example: String,
    val key: String,
    val raw: String?,
) {
    val type: String get() = example.removeSuffix(".json")
}

/**
 * Cada campo de los cuatro mensajes, con lo que no vale en él: que falte —también los que admiten `null`—, otro tipo,
 * un número que no es finito y lo que rechaza el constructor del motor. Están también los que kotlinx.serialization
 * dejaría pasar por buenos (`"12000000"`, `12e6`, `"true"`, `TRUE`), que son los que justifican leer a mano.
 */
private val MALFORMED: List<Broken> = buildList {
    fun broken(
        example: String,
        key: String,
        vararg raws: String?,
    ) = raws.forEach { add(Broken(example, key, it)) }

    // Los instantes: un entero de 64 bits, sin decimales ni exponente, y no un texto ni un booleano (§1.2 y §3.4).
    val notAnInstant = arrayOf(
        null, "null", "\"12000000\"", "12000000.0", "1.2e7", "12e6", "true", "[12000000]", "9223372036854775808",
    )
    listOf("startMicros", "turnMicros", "endMicros").forEach { broken("rep.json", it, *notAnInstant) }
    broken("load.json", "atMicros", *notAnInstant)
    broken("progress.json", "analyzedUpToMicros", *notAnInstant)

    // Las confianzas: un número finito de 0 a 1; el rango lo rechaza el constructor del motor.
    val notAConfidence = arrayOf(null, "null", "\"0.95\"", "true", "-0.01", "1.01", "NaN", "Infinity", "1e400")
    broken("rep.json", "exerciseConfidence", *notAConfidence)
    broken("rep.json", "confidence", *notAConfidence)
    broken("load.json", "confidence", *notAConfidence)

    // Las dos medidas: un número finito, o null; que falte no es que sea null.
    val notAMeasure = arrayOf(null, "\"41.5\"", "true", "NaN", "-Infinity", "1e400", "[41.5]")
    broken("rep.json", "meanConcentricVelocityCmPerS", *notAMeasure)
    broken("rep.json", "rangeOfMotionCm", *notAMeasure)

    // Las marcas: un booleano, o null donde cabe; un número no es un booleano.
    val notAMark = arrayOf(null, "\"true\"", "TRUE", "1", "0", "\"null\"")
    broken("rep.json", "bottomReached", *notAMark)
    broken("rep.json", "topReached", *notAMark)
    broken("load.json", "referenceCardVisible", "null", *notAMark)

    // El ejercicio: uno de los tres por su nombre exacto, o null; ni «no era una serie», que es una respuesta.
    broken("rep.json", "exercise", null, "\"squat\"", "\"NONE\"", "\"\"", "3", "true", "[\"SQUAT\"]")

    // Los discos: una lista de números finitos que pesan algo, o null; el peso lo rechaza el constructor del motor.
    val notDiscs = arrayOf(
        null, "20.0", "\"20+10\"", "{}", "[0.0]", "[-10.0]", "[20.0,true]", "[\"20\"]", "[null]", "[NaN]", "[1e400]",
    )
    broken("load.json", "leftKg", *notDiscs)
    broken("load.json", "rightKg", *notDiscs)

    // El analizador: dos textos que no están vacíos.
    listOf("id", "thresholdsHash").forEach { broken("analyzer.json", it, null, "\"\"", "null", "7", "true", "[\"x\"]") }

    // Lo que rechaza el constructor del motor aunque cada tipo esté bien: un giro antes del inicio o después del fin.
    broken("rep.json", "turnMicros", "11999999", "15100001")
}
