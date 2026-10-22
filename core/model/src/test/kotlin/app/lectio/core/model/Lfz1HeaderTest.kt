package app.lectio.core.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * El JSON de formato de `LFZ1` (G798; contrato de la capa B, §2.1 y §11; `pc/fuerza/protocol.md` §1.2): el escritor de
 * Kotlin da **exactamente** los bytes del ejemplo del contrato, que son los que escribe el de Python; al leer, una
 * clave que falte es un error y una que no se conoce se ignora; y lo que el lector del PC rechazaría no se construye
 * aquí.
 */
class Lfz1HeaderTest : StringSpec({
    val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /** Escrita y leída otra vez con la misma configuración que `Lfz1`, en `:domain`. */
    fun roundTrip(header: Lfz1Header): Lfz1Header =
        json.decodeFromString(Lfz1Header.serializer(), json.encodeToString(Lfz1Header.serializer(), header))

    "la cabecera del ejemplo sale con el JSON exacto del contrato: compacto y con las claves en su orden" {
        json.encodeToString(Lfz1Header.serializer(), SAMPLE) shouldBe SAMPLE_JSON
        json.decodeFromString(Lfz1Header.serializer(), SAMPLE_JSON) shouldBe SAMPLE
    }

    "la barra y los discos van al final, compactos, con sus cinco claves en orden y sus null; sin ellos, nada" {
        val withDiscs = SAMPLE.copy(
            barWeightKg = 20.0,
            discs = listOf(Lfz1Disc(20.0, 2, -13_939_045, 450, 50), Lfz1Disc(5.0, 2, null, null, null)),
        )
        json.encodeToString(Lfz1Header.serializer(), withDiscs) shouldBe SAMPLE_JSON.dropLast(1) +
            ""","barWeightKg":20.0,"discs":[{"weightKg":20.0,"count":2,"colorArgb":-13939045,"diameterMm":450,""" +
            """"thicknessMm":50},{"weightKg":5.0,"count":2,"colorArgb":null,"diameterMm":null,"thicknessMm":null}]}"""
        roundTrip(withDiscs) shouldBe withDiscs
        withClue("una cabecera de antes, sin discos, se lee con los dos a null y se vuelve a escribir igual") {
            json.decodeFromString(Lfz1Header.serializer(), SAMPLE_JSON).discs shouldBe null
            json.encodeToString(Lfz1Header.serializer(), SAMPLE) shouldBe SAMPLE_JSON
        }
        withClue("un inventario vacío se escribe vacío: no es lo mismo que no saberlo") {
            json.encodeToString(Lfz1Header.serializer(), SAMPLE.copy(barWeightKg = 20.0, discs = emptyList())) shouldBe
                SAMPLE_JSON.dropLast(1) + ""","barWeightKg":20.0,"discs":[]}"""
        }
    }

    "al leer dan igual el orden y los espacios, y una clave que no se conoce se ignora" {
        val reordered = """
            { "startedAt": "2026-10-16T18:00:00Z", "lens": "FRONT", "detector": {"v": 3},
              "bitrateBps": 8000000, "fps": 30, "mirrored": true, "rotationDegrees": 270,
              "heightPx": 1080, "widthPx": 1920, "codec": "h264", "sessionId": "sample-0001", "format": "LFZ1" }
        """.trimIndent()
        json.decodeFromString(Lfz1Header.serializer(), reordered) shouldBe SAMPLE
    }

    "una clave que falte es una cabecera inválida, también format, aunque tenga valor por defecto" {
        val full = Json.parseToJsonElement(SAMPLE_JSON).jsonObject
        full.keys shouldBe SAMPLE_KEYS
        SAMPLE_KEYS.forEach { key ->
            withClue("sin $key") {
                shouldThrow<IllegalArgumentException> {
                    json.decodeFromString(Lfz1Header.serializer(), JsonObject(full - key).toString())
                }
            }
        }
    }

    "un format que no es LFZ1 no es una cabecera de este formato, ni al leer ni al construir" {
        val full = Json.parseToJsonElement(SAMPLE_JSON).jsonObject
        listOf("LFZ2", "lfz1", "", "LFZ1 ").forEach { format ->
            withClue("format = «$format»") {
                shouldThrow<IllegalArgumentException> {
                    val other = JsonObject(full + ("format" to JsonPrimitive(format)))
                    json.decodeFromString(Lfz1Header.serializer(), other.toString())
                }
                shouldThrow<IllegalArgumentException> { SAMPLE.copy(format = format) }
            }
        }
    }

    "lo que el lector del PC rechaza tampoco se construye aquí" {
        listOf<Pair<String, () -> Lfz1Header>>(
            "sessionId vacío" to { SAMPLE.copy(sessionId = "") },
            "codec vacío" to { SAMPLE.copy(codec = "") },
            "lens vacío" to { SAMPLE.copy(lens = "") },
            "ancho 0" to { SAMPLE.copy(widthPx = 0) },
            "alto negativo" to { SAMPLE.copy(heightPx = -1080) },
            "fps 0" to { SAMPLE.copy(fps = 0) },
            "tasa 0" to { SAMPLE.copy(bitrateBps = 0) },
            "giro de 45°" to { SAMPLE.copy(rotationDegrees = 45) },
            "giro de 360°" to { SAMPLE.copy(rotationDegrees = 360) },
            "giro de −90°" to { SAMPLE.copy(rotationDegrees = -90) },
        ).forEach { (what, build) ->
            withClue(what) { shouldThrow<IllegalArgumentException> { build() } }
        }
    }

    "startedAt no se interpreta: cualquier texto, también uno que no es un instante, viaja tal cual" {
        listOf("", "ayer por la tarde", "2026-10-16T18:00:00.123456789Z").forEach { text ->
            val header = SAMPLE.copy(startedAt = text)
            roundTrip(header) shouldBe header
        }
    }

    "cualquier cabecera válida vuelve igual de su JSON" {
        checkAll(
            Arb.string(1..64, ID_CHARS),
            Arb.int(1..7_680),
            Arb.int(1..7_680),
            Arb.element(Lfz1Header.ROTATIONS.toList()),
            Arb.boolean(),
            Arb.int(1..240),
            Arb.int(1..Int.MAX_VALUE),
        ) { id, width, height, rotation, mirrored, fps, bitrate ->
            val header = SAMPLE.copy(
                sessionId = id,
                widthPx = width,
                heightPx = height,
                rotationDegrees = rotation,
                mirrored = mirrored,
                fps = fps,
                bitrateBps = bitrate,
            )
            roundTrip(header) shouldBe header
        }
    }
}) {
    private companion object {
        /** Los caracteres de un `{id}` del protocolo: `[A-Za-z0-9_-]` (`protocol.md` §2.1). */
        const val ID_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"

        val SAMPLE = Lfz1Header(
            sessionId = "sample-0001",
            codec = Lfz1Header.CODEC_H264,
            widthPx = 1920,
            heightPx = 1080,
            rotationDegrees = 270,
            mirrored = true,
            fps = 30,
            bitrateBps = 8_000_000,
            lens = StrengthPreferences.FRONT_LENS,
            startedAt = "2026-10-16T18:00:00Z",
        )

        /** Copiado del contrato de la capa B, §11, tal cual. */
        const val SAMPLE_JSON = """{"format":"LFZ1","sessionId":"sample-0001","codec":"h264","widthPx":1920,""" +
            """"heightPx":1080,"rotationDegrees":270,"mirrored":true,"fps":30,"bitrateBps":8000000,"lens":"FRONT",""" +
            """"startedAt":"2026-10-16T18:00:00Z"}"""

        val SAMPLE_KEYS = setOf(
            "format",
            "sessionId",
            "codec",
            "widthPx",
            "heightPx",
            "rotationDegrees",
            "mirrored",
            "fps",
            "bitrateBps",
            "lens",
            "startedAt",
        )
    }
}
