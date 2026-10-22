package app.lectio.data.strength.remote

import app.lectio.core.model.StrengthExercise
import app.lectio.domain.strength.PcEvent
import app.lectio.engine.strength.LoadAlternative
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.PreviousReading
import app.lectio.engine.strength.RepObservation
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.ByteBuffer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * Los ejemplos del protocolo que genera el lado del PC (`pc/fuerza/protocol/examples`, `protocol.md` §5): lo que las
 * pruebas de este módulo mandan y esperan sale de ahí, y no de una copia escrita aquí, para que los dos lados no se
 * separen. La carpeta llega por la propiedad [EXAMPLES_PROPERTY], que pone `build.gradle.kts` en la tarea de test con
 * la carpeta declarada como entrada. **Sin la propiedad o sin el fichero, falla**: una prueba que no encuentra con qué
 * comparar no puede pasar en vacío.
 */

/** La ruta absoluta de `pc/fuerza/protocol/examples`. */
private const val EXAMPLES_PROPERTY = "lectio.lfzExamples"

/** La sesión de `sample.lfz` y de todos los mensajes de ejemplo (`protocol.md` §5.1). */
internal const val SAMPLE_ID = "sample-0001"

/** El SHA-256 de `sample.lfz` (`protocol.md` §5.1), el que trae `ack-final.json`. */
internal const val SAMPLE_SHA256 = "539c70ebc6048b30d05b3bdc0990dbe7bef52280649c3ce5279c1975496b88a9"

/** Un token de prueba con la forma de los del PC: `secrets.token_urlsafe(24)`, 32 caracteres URL-safe. */
internal const val TOKEN = "q3J8vKp2-x_Lm9RtZ0aBcD4eF6gH7iJk"

// Lo que dicen los cuatro ejemplos del detector (`protocol.md` §5.4), en los tipos del motor: los números exactos del
// contrato de la capa D, §1. Son lo esperado, y por eso están escritos aquí: lo que se compara con ellos sale siempre
// de los ficheros (`PcEventsTest`).

/** `analyzer.json`. */
internal val SAMPLE_ANALYZER = PcEvent.Analyzer(id = "fuerza-0.2+pose-x", thresholdsHash = "h-umbrales-1")

/** `rep.json`: una sentadilla de 12 a 15,1 s, con el giro a 13,9 y sin medir la profundidad. */
internal val SAMPLE_REP = RepObservation(
    startMicros = 12_000_000,
    turnMicros = 13_900_000,
    endMicros = 15_100_000,
    exercise = StrengthExercise.SQUAT,
    exerciseConfidence = 0.97,
    confidence = 0.95,
    bottomReached = null,
    topReached = true,
    meanConcentricVelocityCmPerS = 41.5,
    rangeOfMotionCm = null,
)

/** `load.json`: 20 + 10 kg por lado a los 11 s, 80 kg con la barra de 20. */
internal val SAMPLE_LOAD = LoadReading(
    atMicros = 11_000_000,
    leftKg = listOf(20.0, 10.0),
    rightKg = listOf(20.0, 10.0),
    confidence = 0.93,
    referenceCardVisible = true,
)

/**
 * `load-grosor.json` (capa C2a, `protocol.md` §3.4): 60 kg leídos por el grosor con poca confianza, 50 kg —20 frente
 * a 10 + 5, el mismo ancho— y 70 como alternativas, y un toque desde la lectura de los 22 s.
 */
internal val SAMPLE_THICKNESS_LOAD = LoadReading(
    atMicros = 55_000_000,
    leftKg = listOf(20.0),
    rightKg = listOf(20.0),
    confidence = 0.55,
    referenceCardVisible = false,
    method = LoadReading.METHOD_THICKNESS_V1,
    alternatives = listOf(
        LoadAlternative(leftKg = listOf(10.0, 5.0), rightKg = listOf(10.0, 5.0), probability = 0.41),
        LoadAlternative(leftKg = listOf(20.0, 5.0), rightKg = listOf(20.0, 5.0), probability = 0.02),
    ),
    previous = PreviousReading(atMicros = 22_000_000, sameConfidence = 0.4),
)

/** El `analyzedUpToMicros` de `progress.json`. */
internal const val SAMPLE_PROGRESS_MICROS = 16_000_000L

private const val HEADER_PREFIX_BYTES = 8
private const val HEADER_LENGTH_AT = 4
private const val RECORD_PREFIX_BYTES = 18
private const val RECORD_LENGTH_AT = 10

/** Un ejemplo del PC, sus bytes tal cual; sin la propiedad o sin el fichero, falla diciendo por qué. */
internal fun exampleBytes(name: String): ByteArray {
    val dir = withClue(
        "falta la propiedad $EXAMPLES_PROPERTY: la pone data/strength-remote/build.gradle.kts en la tarea de test, " +
            "con pc/fuerza/protocol/examples como entrada; sin ella estas pruebas no tienen con qué comparar",
    ) { System.getProperty(EXAMPLES_PROPERTY).shouldNotBeNull() }
    val file = File(dir, name)
    withClue("no está $file: lo genera pc/fuerza/protocol/examples/generar.py y va en git") {
        file.isFile shouldBe true
    }
    return file.readBytes()
}

internal fun exampleText(name: String): String = exampleBytes(name).decodeToString()

internal fun exampleJson(name: String): JsonElement = Json.parseToJsonElement(exampleText(name))

/**
 * El mensaje de ejemplo [name], compacto, con los campos de [changes] cambiados por su texto **tal cual** —otro tipo,
 * `NaN`, `1e400`, lo que no escribiría nunca un codificador de JSON—, o quitados si su texto es null. Lo demás, como en
 * el ejemplo; un campo nuevo se añade.
 */
internal fun exampleWith(
    name: String,
    vararg changes: Pair<String, String?>,
): String {
    val replaced = changes.toMap()
    val kept = exampleJson(name).jsonObject.filterKeys { it !in replaced }.map { (key, value) -> "\"$key\":$value" }
    val added = replaced.mapNotNull { (key, raw) -> raw?.let { "\"$key\":$it" } }
    return (kept + added).joinToString(separator = ",", prefix = "{", postfix = "}")
}

/** El `type` de un mensaje de texto del directo, o null si no lo tiene. */
internal fun typeOf(text: String): String? = Json.parseToJsonElement(text).jsonObject["type"]?.jsonPrimitive?.content

/**
 * `sample.lfz` partido como lo manda la tableta por el directo (`protocol.md` §3.2): la cabecera entera y después
 * cada registro, uno por mensaje. Lo parte por las longitudes que dice el formato (§1.1 y §1.3), en big-endian, sin
 * pasar por el lector de `:domain`.
 */
internal fun sampleParts(): List<ByteArray> {
    val file = exampleBytes("sample.lfz")
    val bigEndian = ByteBuffer.wrap(file)
    var end = HEADER_PREFIX_BYTES + bigEndian.getInt(HEADER_LENGTH_AT)
    val parts = mutableListOf(file.copyOfRange(0, end))
    while (end < file.size) {
        val start = end
        end = start + RECORD_PREFIX_BYTES + bigEndian.getInt(start + RECORD_LENGTH_AT)
        parts += file.copyOfRange(start, end)
    }
    return parts
}
