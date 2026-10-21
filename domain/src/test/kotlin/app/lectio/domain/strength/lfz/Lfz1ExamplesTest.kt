package app.lectio.domain.strength.lfz

import app.lectio.core.model.Lfz1Disc
import app.lectio.core.model.Lfz1Header
import app.lectio.core.model.StrengthPreferences
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat

/**
 * Los dos lados del formato, contra los mismos bytes (G741; contrato de la capa B, §11; `pc/fuerza/protocol.md` §5):
 * `sample.lfz` y `truncated.lfz` los genera `pc/fuerza/protocol/examples/generar.py` sin pasar por el código del PC,
 * los lee también el lado de Python, y aquí **el escritor de Kotlin tiene que dar `sample.lfz` byte a byte** y el
 * lector tiene que leer los dos como dice el contrato. Si una de las dos definiciones se separa, falla un test y no una
 * sesión. Desde la capa C1, la cabecera del ejemplo lleva la barra y un disco (contrato de la capa C1 §1).
 *
 * La carpeta llega por la propiedad [PROPERTY], que pone `domain/build.gradle.kts` en la tarea de test, con la carpeta
 * declarada como entrada. **Sin la propiedad o sin los ficheros, falla**: un test que no encuentra lo que compara no
 * puede pasar en vacío. Además del fichero, el tamaño y el SHA-256 de `sample.lfz` van escritos aquí, copiados de
 * `protocol.md` §5.1, para que un ejemplo regenerado mal tampoco pase.
 */
class Lfz1ExamplesTest : StringSpec({

    "el escritor de Kotlin da sample.lfz byte a byte" {
        val written = sampleWritten()
        written.size shouldBe 495
        sha256(written) shouldBe SAMPLE_SHA256
        val file = example("sample.lfz")
        withClue("sample.lfz no es lo que escribe Lfz1 con la cabecera y los cuatro registros del contrato §11") {
            file.toList() shouldContainExactly written.toList()
        }
    }

    "sample.lfz se lee entero: la cabecera del contrato y sus cuatro registros, sin cola" {
        val reader = Lfz1Reader(ByteArrayInputStream(example("sample.lfz")))
        reader.header shouldBe SAMPLE_HEADER
        reader.records().toList() shouldBe SAMPLE_RECORDS
        reader.finished.shouldBeTrue()
        reader.tailBytesIgnored shouldBe 0
    }

    "truncated.lfz da los tres primeros registros, y el cuarto, cortado, es la cola: 39 bytes menos los 7 que faltan" {
        val file = example("truncated.lfz")
        file.size shouldBe 488
        val reader = Lfz1Reader(ByteArrayInputStream(file))
        reader.header shouldBe SAMPLE_HEADER
        reader.records().toList() shouldBe SAMPLE_RECORDS.take(3)
        reader.tailBytesIgnored shouldBe SAMPLE_RECORDS[3].encodedSize - 7
        reader.tailBytesIgnored shouldBe 32
    }

    "scan dice de los dos lo que necesita la tableta: los fotogramas, el último instante y la cola" {
        val whole = Lfz1.scan(ByteArrayInputStream(example("sample.lfz")))
        whole.header shouldBe SAMPLE_HEADER
        whole.frames shouldBe 3
        whole.lastPtsMicros shouldBe 66_667
        whole.tailBytesIgnored shouldBe 0
        val cut = Lfz1.scan(ByteArrayInputStream(example("truncated.lfz")))
        cut.frames shouldBe 2
        cut.lastPtsMicros shouldBe 33_333
        cut.tailBytesIgnored shouldBe 32
    }
}) {
    private companion object {
        /** La que pone `domain/build.gradle.kts`: la ruta absoluta de `pc/fuerza/protocol/examples`. */
        const val PROPERTY = "lectio.lfzExamples"

        /** `protocol.md` §5.1. */
        const val SAMPLE_SHA256 = "539c70ebc6048b30d05b3bdc0990dbe7bef52280649c3ce5279c1975496b88a9"

        val SAMPLE_HEADER = Lfz1Header(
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
            barWeightKg = 20.0,
            discs = listOf(
                Lfz1Disc(weightKg = 20.0, count = 2, colorArgb = -13_939_045, diameterMm = 450, thicknessMm = 50),
            ),
        )

        private val START_CODE = byteArrayOf(0, 0, 0, 1)

        /** Los cuatro registros del contrato §11. */
        val SAMPLE_RECORDS = listOf(
            Lfz1Record(
                Lfz1.KIND_CONFIG,
                0,
                0,
                START_CODE + bytes(0x67, 0x42, 0xC0, 0x1F) + START_CODE + bytes(0x68, 0xCE, 0x3C, 0x80),
            ),
            Lfz1Record(Lfz1.KIND_FRAME, Lfz1.FLAG_KEY_FRAME, 0, START_CODE + bytes(0x65) + ByteArray(32) { 0x11 }),
            Lfz1Record(Lfz1.KIND_FRAME, 0, 33_333, START_CODE + bytes(0x41) + ByteArray(16) { 0x22 }),
            Lfz1Record(Lfz1.KIND_FRAME, 0, 66_667, START_CODE + bytes(0x41) + ByteArray(16) { 0x33 }),
        )

        fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        fun sampleWritten(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(Lfz1.encodeHeader(SAMPLE_HEADER))
            SAMPLE_RECORDS.forEach { out.write(Lfz1.encodeRecord(it.kind, it.flags, it.ptsMicros, it.payload)) }
            return out.toByteArray()
        }

        fun sha256(bytes: ByteArray): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

        /** Un ejemplo del PC; sin la propiedad o sin el fichero, falla diciendo por qué. */
        fun example(name: String): ByteArray {
            val dir = withClue(
                "falta la propiedad $PROPERTY: la pone domain/build.gradle.kts en la tarea de test, con " +
                    "pc/fuerza/protocol/examples como entrada; sin ella este test no tiene con qué comparar",
            ) { System.getProperty(PROPERTY).shouldNotBeNull() }
            val file = File(dir, name)
            withClue("no está $file: lo genera pc/fuerza/protocol/examples/generar.py y va en git") {
                file.isFile shouldBe true
            }
            return file.readBytes()
        }
    }
}
