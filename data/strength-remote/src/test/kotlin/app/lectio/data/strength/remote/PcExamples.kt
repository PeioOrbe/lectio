package app.lectio.data.strength.remote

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
internal const val SAMPLE_SHA256 = "1bed46b7322bab3964b60b6c64337f3bbc7f9b56bf556c29e8f21607bacb8261"

/** Un token de prueba con la forma de los del PC: `secrets.token_urlsafe(24)`, 32 caracteres URL-safe. */
internal const val TOKEN = "q3J8vKp2-x_Lm9RtZ0aBcD4eF6gH7iJk"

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
