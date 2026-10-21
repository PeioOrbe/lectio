package app.lectio.data.strength.remote

import app.lectio.domain.strength.PcEvent
import app.lectio.engine.strength.PreviousReading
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

    "la lectura por el grosor se lee con sus tres campos, y los de antes sin ellos: ausentes, null o vacía (capa C2a)" {
        pcEventOf(exampleText("load-grosor.json")) shouldBe PcEvent.Load(SAMPLE_THICKNESS_LOAD)
        withClue("los tres, escritos a null, son como ausentes") {
            val nulls = exampleWith("load.json", "method" to "null", "alternatives" to "null", "previous" to "null")
            pcEventOf(nulls) shouldBe PcEvent.Load(SAMPLE_LOAD)
        }
        withClue("el guion de la carga por el grosor se lee entero: tres lecturas y quince reps, en su orden") {
            val events = exampleText("guion-grosor.jsonl").lines().filter { it.isNotBlank() }.map(::pcEventOf)
            events.filterIsInstance<PcEvent.Load>().map { it.reading.atMicros } shouldBe
                listOf(3_000_000L, 22_000_000L, 40_000_000L)
            events.filterIsInstance<PcEvent.Rep>().size shouldBe 15
            events.filterIsInstance<PcEvent.Load>().last() shouldBe PcEvent.Load(SAMPLE_THICKNESS_LOAD)
            events.filterIsInstance<PcEvent.Load>()[1].reading.previous shouldBe
                PreviousReading(atMicros = 3_000_000, sameConfidence = 0.99)
        }
    }

    "cada una de las doce malformaciones de la lectura por el grosor es Malformed (protocol.md §3.1, en su orden)" {
        THICKNESS_MALFORMED.forEachIndexed { index, changes ->
            val text = exampleWith("load-grosor.json", *changes)
            withClue("regla ${index + 1}: $text") { pcEventOf(text) shouldBe PcEvent.Malformed("load") }
        }
        withClue("y las otras formas de las reglas 2, 3 y 12") {
            listOf(
                arrayOf("alternatives" to "[7]"),
                arrayOf("alternatives" to """[{"leftKg":[10.0,5.0],"rightKg":null,"probability":0.41}]"""),
                arrayOf("alternatives" to """[{"leftKg":[10.0,5.0],"rightKg":[10.0,5.0],"probability":"0.41"}]"""),
                arrayOf("previous" to "[22000000, 0.4]"),
                arrayOf("previous" to """{"atMicros":22000000.0,"sameConfidence":0.4}"""),
                arrayOf("previous" to """{"atMicros":22000000,"sameConfidence":"0.4"}"""),
                arrayOf("previous" to """{"atMicros":22000000,"sameConfidence":1.2}"""),
            ).forEach { changes ->
                val text = exampleWith("load-grosor.json", *changes)
                withClue(text) { pcEventOf(text) shouldBe PcEvent.Malformed("load") }
            }
        }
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

/**
 * Las doce malformaciones de los tres campos de la lectura por el grosor (`protocol.md` §3.1), **una por regla y en su
 * orden**, sobre `load-grosor.json`: los mismos casos que `pc/fuerza/tests/test_replay.py`. Las 1 a 3 son de tipo y
 * las mira la lectura del mensaje; las 4 a 12, de valor, y las miran los constructores del motor.
 */
private val THICKNESS_MALFORMED: List<Array<Pair<String, String?>>> = listOf(
    // 1: un método que no es texto.
    arrayOf("method" to "7"),
    // 2: unas alternativas que no son una lista de objetos completos: a una le falta la probabilidad.
    arrayOf("alternatives" to """[{"leftKg":[10.0,5.0],"rightKg":[10.0,5.0]}]"""),
    // 3: una lectura anterior sin su confianza.
    arrayOf("previous" to """{"atMicros":22000000}"""),
    // 4: un método vacío.
    arrayOf("method" to "\"\""),
    // 5: cuatro alternativas.
    arrayOf(
        "alternatives" to listOf("[10.0,5.0]" to 0.1, "[20.0,5.0]" to 0.05, "[10.0]" to 0.02, "[5.0]" to 0.01)
            .joinToString(",", "[", "]") { (side, p) -> """{"leftKg":$side,"rightKg":$side,"probability":$p}""" },
    ),
    // 6: un disco de una alternativa que no pesa.
    arrayOf("alternatives" to """[{"leftKg":[0.0],"rightKg":[0.0],"probability":0.41}]"""),
    // 7: las probabilidades crecen.
    arrayOf(
        "alternatives" to
            """[{"leftKg":[10.0,5.0],"rightKg":[10.0,5.0],"probability":0.02},""" +
            """{"leftKg":[20.0,5.0],"rightKg":[20.0,5.0],"probability":0.41}]""",
    ),
    // 8: los dos lados de una alternativa no suman lo mismo.
    arrayOf("alternatives" to """[{"leftKg":[10.0,5.0],"rightKg":[10.0],"probability":0.41}]"""),
    // 9: dos alternativas suman lo mismo por lado.
    arrayOf(
        "alternatives" to
            """[{"leftKg":[10.0,5.0],"rightKg":[10.0,5.0],"probability":0.41},""" +
            """{"leftKg":[15.0],"rightKg":[15.0],"probability":0.02}]""",
    ),
    // 10: una alternativa con la suma de lo leído (20 por lado).
    arrayOf("alternatives" to """[{"leftKg":[15.0,5.0],"rightKg":[15.0,5.0],"probability":0.41}]"""),
    // 11: la confianza y las alternativas pasan de 1.
    arrayOf("confidence" to "0.6"),
    // 12: la lectura anterior no es de antes.
    arrayOf("previous" to """{"atMicros":40000000,"sameConfidence":0.4}"""),
)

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
