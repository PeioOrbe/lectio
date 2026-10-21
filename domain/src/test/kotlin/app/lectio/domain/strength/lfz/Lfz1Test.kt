package app.lectio.domain.strength.lfz

import app.lectio.core.model.Lfz1Disc
import app.lectio.core.model.Lfz1Header
import app.lectio.core.model.StrengthPreferences
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * El formato `LFZ1` (G741; contrato de la capa B, §2; `pc/fuerza/protocol.md` §1): la cabecera y los registros
 * byte a byte, lo que se lee de un fichero entero, cortado o con basura al final, y lo que hace inválida una cabecera.
 * Los bytes esperados de los registros del ejemplo (sus CRC-32 y sus prefijos) están calculados aparte, con `zlib` de
 * Python, y son los de la tabla de `protocol.md` §5.1: no salen de este código.
 */
class Lfz1Test : StringSpec({

    "la cabecera: LFZ1, la longitud del JSON en big-endian y el JSON compacto en el orden del contrato" {
        val header = Lfz1.encodeHeader(SAMPLE_HEADER)
        header.size shouldBe 215
        header.copyOfRange(0, 8).toList() shouldContainExactly bytes(0x4C, 0x46, 0x5A, 0x31, 0x00, 0x00, 0x00, 0xCF)
        String(header.copyOfRange(8, header.size), Charsets.UTF_8) shouldBe SAMPLE_JSON
    }

    "un registro: kind, flags, pts, longitud y CRC-32 en big-endian, y el payload tal cual" {
        val config = Lfz1.encodeRecord(Lfz1.KIND_CONFIG, 0, 0, SAMPLE_CONFIG)
        config.copyOfRange(0, 18).toList() shouldContainExactly bytes(
            0x01, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0x00, 0x00, 0x00, 0x10, 0x2E, 0x8D, 0x83, 0xB1,
        )
        config.copyOfRange(18, config.size).toList() shouldContainExactly SAMPLE_CONFIG.toList()

        val third = Lfz1.encodeRecord(Lfz1.KIND_FRAME, 0, 33_333, payloadOf(0x41, 16, 0x22))
        third.copyOfRange(0, 18).toList() shouldContainExactly bytes(
            0x02, 0x00, 0, 0, 0, 0, 0, 0, 0x82, 0x35, 0x00, 0x00, 0x00, 0x15, 0xA7, 0x23, 0x23, 0x86,
        )
        Lfz1.crc32(payloadOf(0x65, 32, 0x11)) shouldBe 0xF1018B77L
        Lfz1.crc32(payloadOf(0x41, 16, 0x33)) shouldBe 0x23515F8BL
    }

    "un pts negativo o enorme viaja en sus ocho bytes con signo" {
        listOf(-1L, Long.MIN_VALUE, Long.MAX_VALUE, 0L).forEach { pts ->
            val record = Lfz1.encodeRecord(Lfz1.KIND_FRAME, 0, pts, ByteArray(3))
            ByteBuffer.wrap(record).getLong(2) shouldBe pts
            readAll(Lfz1.encodeHeader(SAMPLE_HEADER) + record).records.single().ptsMicros shouldBe pts
        }
    }

    "lo que se escribe se lee igual: la cabecera, todos los registros y ninguna cola" {
        checkAll(HEADERS, Arb.list(RECORDS, 0..12)) { header, records ->
            val read = readAll(fileOf(header, records))
            read.header shouldBe header
            read.records shouldBe records
            read.tail shouldBe 0
        }
    }

    "un fichero cortado en cualquier sitio da los registros enteros de antes del corte, y el resto es cola" {
        checkAll(HEADERS, Arb.list(RECORDS, 1..8), Arb.int(0..Int.MAX_VALUE)) { header, records, seed ->
            val file = fileOf(header, records)
            val headerSize = Lfz1.encodeHeader(header).size
            val cut = headerSize + seed % (file.size - headerSize + 1)
            var consumed = headerSize.toLong()
            val whole = records.takeWhile { record ->
                (consumed + record.encodedSize <= cut).also { fits -> if (fits) consumed += record.encodedSize }
            }
            val read = readAll(file.copyOf(cut))
            withClue("cortado en $cut de ${file.size}") {
                read.records shouldBe whole
                read.tail shouldBe cut - consumed
            }
        }
    }

    "un byte cambiado en un payload para la lectura en ese registro: el CRC-32 lo ve siempre" {
        checkAll(HEADERS, Arb.list(RECORDS, 1..8), Arb.int(0..Int.MAX_VALUE)) { header, records, seed ->
            val candidates = records.indices.filter { records[it].payload.isNotEmpty() }
            if (candidates.isNotEmpty()) {
                val broken = candidates[seed % candidates.size]
                val file = fileOf(header, records)
                val start = Lfz1.encodeHeader(header).size + records.take(broken).sumOf { it.encodedSize }
                val at = (start + Lfz1.RECORD_PREFIX_BYTES + seed % records[broken].payload.size).toInt()
                val corrupted = file.copyOf()
                corrupted[at] = (corrupted[at] + 1).toByte()
                val read = readAll(corrupted)
                read.records shouldBe records.take(broken)
                read.tail shouldBe file.size - start
            }
        }
    }

    "ceros o basura al final son cola ignorada, no un error" {
        val good = fileOf(SAMPLE_HEADER, listOf(Lfz1Record(Lfz1.KIND_CONFIG, 0, 0, SAMPLE_CONFIG)))
        val garbage = bytes(0xFF, 1, 2, 3).toByteArray()
        val tails = listOf(ByteArray(1), ByteArray(17), ByteArray(18), ByteArray(4_096), garbage)
        tails.forEach {
            val read = readAll(good + it)
            withClue("${it.size} bytes de cola") {
                read.records.size shouldBe 1
                read.tail shouldBe it.size.toLong()
            }
        }
    }

    "un kind, unas flags o una longitud que no existen paran la lectura ahí, también con el CRC bien" {
        val header = Lfz1.encodeHeader(SAMPLE_HEADER)
        val good = Lfz1.encodeRecord(Lfz1.KIND_FRAME, Lfz1.FLAG_KEY_FRAME, 0, payloadOf(0x65, 32, 0x11))
        listOf(
            "kind 0" to rawRecord(kind = 0, flags = 0, payload = SAMPLE_CONFIG),
            "kind 3" to rawRecord(kind = 3, flags = 0, payload = SAMPLE_CONFIG),
            "kind 255" to rawRecord(kind = 255, flags = 0, payload = SAMPLE_CONFIG),
            "flags 2" to rawRecord(kind = 2, flags = 2, payload = SAMPLE_CONFIG),
            "flags 0x80" to rawRecord(kind = 2, flags = 0x80, payload = SAMPLE_CONFIG),
            "flags 0xFF" to rawRecord(kind = 1, flags = 0xFF, payload = SAMPLE_CONFIG),
            "8 MiB + 1" to rawPrefix(kind = 2, flags = 0, length = 8L * 1024 * 1024 + 1, crc = 0),
            "4 GiB − 1" to rawPrefix(kind = 2, flags = 0, length = 0xFFFF_FFFFL, crc = 0),
            "CRC distinto" to rawRecord(kind = 2, flags = 0, payload = SAMPLE_CONFIG, crc = 0x2E8D83B0),
        ).forEach { (what, bad) ->
            withClue(what) {
                val read = readAll(header + good + bad + good)
                read.records.size shouldBe 1
                read.tail shouldBe (bad.size + good.size).toLong()
            }
        }
    }

    "lo que el formato admite y nadie escribe también se lee: un payload vacío y el bit de clave en la configuración" {
        val empty = rawRecord(kind = 2, flags = 0, payload = ByteArray(0))
        empty.copyOfRange(14, 18).toList() shouldContainExactly bytes(0, 0, 0, 0)
        val keyedConfig = rawRecord(kind = 1, flags = 1, payload = SAMPLE_CONFIG)
        val read = readAll(Lfz1.encodeHeader(SAMPLE_HEADER) + empty + keyedConfig)
        read.records.size shouldBe 2
        read.tail shouldBe 0
        read.records[0].payload.size shouldBe 0
        read.records[1].isConfig.shouldBeTrue()
        withClue("en la configuración, el bit 0 no significa nada") { read.records[1].isKeyFrame.shouldBeFalse() }
    }

    "un payload de 8 MiB justos cabe; uno más, no se escribe" {
        val max = ByteArray(Lfz1.MAX_PAYLOAD_BYTES) { (it % 7).toByte() }
        val read = readAll(Lfz1.encodeHeader(SAMPLE_HEADER) + Lfz1.encodeRecord(Lfz1.KIND_FRAME, 1, 0, max))
        read.records.single().payload.size shouldBe 8 * 1024 * 1024
        shouldThrow<IllegalArgumentException> {
            Lfz1.encodeRecord(Lfz1.KIND_FRAME, 1, 0, ByteArray(Lfz1.MAX_PAYLOAD_BYTES + 1))
        }
    }

    "el escritor no escribe lo que el lector no aceptaría" {
        listOf(0, 3, -1, 256).forEach { kind ->
            withClue("kind $kind") {
                shouldThrow<IllegalArgumentException> { Lfz1.encodeRecord(kind, 0, 0, ByteArray(1)) }
            }
        }
        listOf(2, 3, 0x80, -1).forEach { flags ->
            withClue("flags $flags") {
                shouldThrow<IllegalArgumentException> { Lfz1.encodeRecord(Lfz1.KIND_FRAME, flags, 0, ByteArray(1)) }
            }
        }
    }

    "una cabecera inválida es un error, no una grabación vacía" {
        val json = SAMPLE_JSON.toByteArray()
        listOf(
            "vacío" to ByteArray(0),
            "tres bytes" to "LFZ".toByteArray(),
            "otro formato" to "LFZ2".toByteArray() + u32(json.size) + json,
            "en minúsculas" to "lfz1".toByteArray() + u32(json.size) + json,
            "longitud 0" to "LFZ1".toByteArray() + u32(0),
            "longitud de más de 64 KiB" to "LFZ1".toByteArray() + u32(65_537) + ByteArray(65_537) { ' '.code.toByte() },
            "longitud que no llega" to "LFZ1".toByteArray() + u32(json.size) + json.copyOf(json.size - 1),
            "UTF-8 roto" to headerBytes(byteArrayOf('{'.code.toByte(), 0xC3.toByte(), '}'.code.toByte())),
            "no es JSON" to headerBytes("format=LFZ1".toByteArray()),
            "un array" to headerBytes("[1,2,3]".toByteArray()),
        ).forEach { (what, file) ->
            withClue(what) { shouldThrow<Lfz1FormatException> { Lfz1Reader(ByteArrayInputStream(file)) } }
        }
    }

    "una cabecera sin uno de sus once campos no vale, sea cual sea" {
        val full = Json.parseToJsonElement(SAMPLE_JSON).jsonObject
        full.keys.forEach { key ->
            withClue("sin $key") { shouldThrow<Lfz1FormatException> { readJson(JsonObject(full - key).toString()) } }
        }
    }

    "un campo con otro tipo JSON no vale, como en el PC: un entero es un entero de 32 bits, sin decimales ni comillas" {
        val full = Json.parseToJsonElement(SAMPLE_JSON).jsonObject
        listOf(
            "widthPx" to "\"1920\"",
            "widthPx" to "1920.0",
            "widthPx" to "192e1",
            "widthPx" to "true",
            "widthPx" to "null",
            "widthPx" to "2147483648",
            "fps" to "30.5",
            "mirrored" to "1",
            "mirrored" to "\"true\"",
            "sessionId" to "1",
            "startedAt" to "1792000000000",
            "format" to "null",
            "lens" to "[\"FRONT\"]",
        ).forEach { (key, raw) ->
            val text = JsonObject(full + (key to Json.parseToJsonElement(raw))).toString()
            withClue("$key = $raw") { shouldThrow<Lfz1FormatException> { readJson(text) } }
        }
    }

    "lo que el lector del PC rechaza tampoco se lee aquí: valores fuera de lo que el formato admite" {
        val full = Json.parseToJsonElement(SAMPLE_JSON).jsonObject
        listOf(
            "format" to JsonPrimitive("LFZ2"),
            "sessionId" to JsonPrimitive(""),
            "codec" to JsonPrimitive(""),
            "lens" to JsonPrimitive(""),
            "widthPx" to JsonPrimitive(0),
            "heightPx" to JsonPrimitive(-1080),
            "fps" to JsonPrimitive(0),
            "bitrateBps" to JsonPrimitive(-1),
            "rotationDegrees" to JsonPrimitive(45),
            "rotationDegrees" to JsonPrimitive(-90),
        ).forEach { (key, value) ->
            withClue("$key = $value") {
                shouldThrow<Lfz1FormatException> { readJson(JsonObject(full + (key to value)).toString()) }
            }
        }
    }

    "lo que no se conoce se ignora, el orden y los espacios dan igual, y startedAt no se interpreta" {
        val full = Json.parseToJsonElement(SAMPLE_JSON).jsonObject
        val reversed = full.entries.reversed().associate { it.toPair() }
        val extended = JsonObject(mapOf("detector" to Json.parseToJsonElement("""{"v":3}""")) + reversed)
        readJson(" \n" + extended.toString() + " ") shouldBe SAMPLE_HEADER
        val anyText = JsonObject(full + ("startedAt" to JsonPrimitive("el martes")))
        readJson(anyText.toString()).startedAt shouldBe "el martes"
        val minusZero = JsonObject(full + ("rotationDegrees" to Json.parseToJsonElement("-0")))
        readJson(minusZero.toString()).rotationDegrees shouldBe 0
    }

    "la barra y los discos son opcionales; si están, con su tipo: uno mal escrito invalida la cabecera, como en el PC" {
        val disc = """{"weightKg":20.0,"count":2,"colorArgb":-13939045,"diameterMm":450,"thicknessMm":50}"""
        val unmeasured = """{"weightKg":5,"count":2,"colorArgb":null,"diameterMm":null,"thicknessMm":null,"x":1}"""
        val full = Json.parseToJsonElement(SAMPLE_JSON).jsonObject
        val good = JsonObject(
            full + ("barWeightKg" to Json.parseToJsonElement("20.0")) +
                ("discs" to Json.parseToJsonElement("[$disc,$unmeasured]")),
        )
        val read = readJson(good.toString())
        read.barWeightKg shouldBe 20.0
        read.discs shouldBe listOf(Lfz1Disc(20.0, 2, -13_939_045, 450, 50), Lfz1Disc(5.0, 2, null, null, null))
        withClue("una de antes, sin ninguno de los dos, se sigue leyendo") { readJson(SAMPLE_JSON).discs shouldBe null }
        withClue("un null vale lo que si no estuviera, como en el PC") {
            val nulls = JsonObject(full + ("barWeightKg" to JsonNull) + ("discs" to JsonNull))
            readJson(nulls.toString()) shouldBe SAMPLE_HEADER
        }
        listOf(
            "barWeightKg" to "\"20\"",
            "barWeightKg" to "true",
            "discs" to "{}",
            "discs" to "[1]",
            "discs" to "[${disc.replace("\"count\":2", "\"count\":2.0")}]",
            "discs" to "[${disc.replace(",\"thicknessMm\":50", "")}]",
            "discs" to "[${disc.replace("-13939045", "\"rojo\"")}]",
            "discs" to "[${disc.replace("20.0", "\"20\"")}]",
            "discs" to "[${disc.replace("\"weightKg\":20.0", "\"weightKg\":null")}]",
        ).forEach { (key, raw) ->
            withClue("$key = $raw") {
                shouldThrow<Lfz1FormatException> {
                    readJson(JsonObject(good + (key to Json.parseToJsonElement(raw))).toString())
                }
            }
        }
    }

    "un JSON de formato de 64 KiB justos todavía es una cabecera; uno más, no" {
        // El del ejemplo con una clave desconocida de relleno, en ASCII: tantos caracteres como bytes.
        val prefix = SAMPLE_JSON.dropLast(1) + ",\"x\":\""
        val suffix = "\"}"
        val pad = 65_536 - prefix.length - suffix.length
        val exact = (prefix + "a".repeat(pad) + suffix).toByteArray()
        exact.size shouldBe 65_536
        Lfz1Reader(ByteArrayInputStream(headerBytes(exact))).header shouldBe SAMPLE_HEADER
        val over = (prefix + "a".repeat(pad + 1) + suffix).toByteArray()
        shouldThrow<Lfz1FormatException> { Lfz1Reader(ByteArrayInputStream(headerBytes(over))) }
    }

    "la lista de campos del lector es la de Lfz1Header, en su orden y con su tipo JSON" {
        val json = Json { encodeDefaults = true }
        val written = json.encodeToJsonElement(Lfz1Header.serializer(), SAMPLE_HEADER).jsonObject
        HEADER_FIELDS.keys.toList() shouldContainExactly written.keys.toList()
        written.forEach { (key, value) ->
            val primitive = value as JsonPrimitive
            val type = when {
                primitive.isString -> HeaderFieldType.TEXT
                primitive.content == "true" || primitive.content == "false" -> HeaderFieldType.BOOLEAN
                else -> HeaderFieldType.INTEGER
            }
            withClue(key) { HEADER_FIELDS[key] shouldBe type }
        }
    }

    "scan cuenta solo los fotogramas, da el instante del último y la cola, sin lanzar por una cabecera mala" {
        val records = listOf(
            Lfz1Record(Lfz1.KIND_CONFIG, 0, 0, SAMPLE_CONFIG),
            Lfz1Record(Lfz1.KIND_FRAME, 1, 0, payloadOf(0x65, 32, 0x11)),
            Lfz1Record(Lfz1.KIND_FRAME, 0, 33_333, payloadOf(0x41, 16, 0x22)),
            Lfz1Record(Lfz1.KIND_CONFIG, 0, 0, SAMPLE_CONFIG),
        )
        val file = fileOf(SAMPLE_HEADER, records)
        val scan = Lfz1.scan(ByteArrayInputStream(file + ByteArray(5)))
        scan.header shouldBe SAMPLE_HEADER
        scan.frames shouldBe 2
        scan.lastPtsMicros shouldBe 33_333
        scan.tailBytesIgnored shouldBe 5

        val onlyHeader = Lfz1.scan(ByteArrayInputStream(Lfz1.encodeHeader(SAMPLE_HEADER)))
        onlyHeader.frames shouldBe 0
        onlyHeader.lastPtsMicros.shouldBeNull()
        onlyHeader.tailBytesIgnored shouldBe 0

        val broken = "LFZ2".toByteArray() + file.copyOfRange(4, file.size)
        val unreadable = Lfz1.scan(ByteArrayInputStream(broken))
        unreadable.header.shouldBeNull()
        unreadable.frames shouldBe 0
        unreadable.lastPtsMicros.shouldBeNull()
        unreadable.tailBytesIgnored shouldBe broken.size.toLong()
        Lfz1.scan(ByteArrayInputStream(ByteArray(0))).tailBytesIgnored shouldBe 0
    }

    "el kind de un registro ya codificado es su primer byte" {
        Lfz1.kindOf(Lfz1.encodeRecord(Lfz1.KIND_CONFIG, 0, 0, SAMPLE_CONFIG)) shouldBe 1
        Lfz1.kindOf(Lfz1.encodeRecord(Lfz1.KIND_FRAME, 1, 9, SAMPLE_CONFIG)) shouldBe 2
        Lfz1.kindOf(byteArrayOf(0xFF.toByte())) shouldBe 255
        Lfz1.kindOf(ByteArray(0)).shouldBeNull()
    }

    "leer más allá del final no da nada más" {
        val reader = Lfz1Reader(ByteArrayInputStream(fileOf(SAMPLE_HEADER, emptyList())))
        reader.next().shouldBeNull()
        reader.finished.shouldBeTrue()
        reader.next().shouldBeNull()
        reader.records().toList().shouldBeEmpty()
        reader.tailBytesIgnored shouldBe 0
    }
}) {
    /** Lo leído de un fichero entero. */
    private class Read(
        val header: Lfz1Header,
        val records: List<Lfz1Record>,
        val tail: Long,
    )

    private companion object {
        const val ID_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"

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
        )

        /** Copiado del contrato de la capa B, §11, tal cual. */
        const val SAMPLE_JSON = """{"format":"LFZ1","sessionId":"sample-0001","codec":"h264","widthPx":1920,""" +
            """"heightPx":1080,"rotationDegrees":270,"mirrored":true,"fps":30,"bitrateBps":8000000,"lens":"FRONT",""" +
            """"startedAt":"2026-10-16T18:00:00Z"}"""

        /** `00 00 00 01 67 42 C0 1F 00 00 00 01 68 CE 3C 80`: el SPS y el PPS del ejemplo. */
        val SAMPLE_CONFIG: ByteArray =
            bytes(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0xC0, 0x1F, 0x00, 0x00, 0x00, 0x01, 0x68, 0xCE, 0x3C, 0x80)
                .toByteArray()

        val HEADERS = arbitrary { rs ->
            val random = rs.random
            Lfz1Header(
                sessionId = List(random.nextInt(1, 65)) { ID_CHARS[random.nextInt(ID_CHARS.length)] }.joinToString(""),
                codec = Lfz1Header.CODEC_H264,
                widthPx = random.nextInt(1, 7_681),
                heightPx = random.nextInt(1, 7_681),
                rotationDegrees = Lfz1Header.ROTATIONS.elementAt(random.nextInt(4)),
                mirrored = random.nextBoolean(),
                fps = random.nextInt(1, 241),
                bitrateBps = random.nextInt(1, Int.MAX_VALUE),
                lens = StrengthPreferences.FRONT_LENS,
                startedAt = Instant.ofEpochMilli(random.nextLong(0, 4_000_000_000_000)).toString(),
            )
        }

        /** Un registro cualquiera que el formato admite: uno de cada cinco, de configuración; con o sin el bit 0. */
        val RECORDS = arbitrary { rs ->
            val random = rs.random
            val kind = if (random.nextInt(5) == 0) Lfz1.KIND_CONFIG else Lfz1.KIND_FRAME
            val payload = ByteArray(random.nextInt(0, 300)).also { random.nextBytes(it) }
            Lfz1Record(kind, random.nextInt(2), random.nextLong(), payload)
        }

        fun bytes(vararg values: Int): List<Byte> = values.map { it.toByte() }

        fun payloadOf(
            nalType: Int,
            fillCount: Int,
            fill: Int,
        ): ByteArray = bytes(0, 0, 0, 1, nalType).toByteArray() + ByteArray(fillCount) { fill.toByte() }

        fun u32(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

        fun headerBytes(json: ByteArray): ByteArray = "LFZ1".toByteArray() + u32(json.size) + json

        fun fileOf(
            header: Lfz1Header,
            records: List<Lfz1Record>,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(Lfz1.encodeHeader(header))
            records.forEach { out.write(it.encode()) }
            return out.toByteArray()
        }

        /** Un registro escrito a mano, sin las comprobaciones del escritor; el CRC, el de verdad si no se dice otro. */
        fun rawRecord(
            kind: Int,
            flags: Int,
            payload: ByteArray,
            crc: Long = Lfz1.crc32(payload),
        ): ByteArray = rawPrefix(kind, flags, payload.size.toLong(), crc) + payload

        fun rawPrefix(
            kind: Int,
            flags: Int,
            length: Long,
            crc: Long,
        ): ByteArray = ByteBuffer.allocate(18)
            .put(kind.toByte())
            .put(flags.toByte())
            .putLong(0)
            .putInt(length.toInt())
            .putInt(crc.toInt())
            .array()

        fun readJson(json: String): Lfz1Header =
            Lfz1Reader(ByteArrayInputStream(headerBytes(json.toByteArray()))).header

        fun readAll(file: ByteArray): Read {
            val reader = Lfz1Reader(ByteArrayInputStream(file))
            val records = reader.records().toList()
            reader.finished.shouldBeTrue()
            return Read(reader.header, records, reader.tailBytesIgnored)
        }
    }
}
