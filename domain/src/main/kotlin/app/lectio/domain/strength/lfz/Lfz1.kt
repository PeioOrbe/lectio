package app.lectio.domain.strength.lfz

import app.lectio.core.model.Lfz1Header
import app.lectio.domain.strength.LfzScan
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Objects
import java.util.zip.CRC32
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * El formato de las grabaciones de la fuerza, `LFZ1` (fase 12, G741; `pc/fuerza/protocol.md` §1): la **única**
 * definición en Kotlin, y la del PC está en `pc/fuerza/fuerza/records.py`. Las dos leen y escriben los mismos bytes, y
 * lo comprueban sus tests contra `pc/fuerza/protocol/examples/sample.lfz` y `truncated.lfz`.
 *
 * **Por qué un formato propio y no un MP4**: el MP4 de `MediaMuxer` no se puede leer si el proceso muere antes de
 * `stop()`, y las sesiones interrumpidas son un caso de esta fase. Con registros que se añaden uno detrás de otro, todo
 * lo escrito hasta el último registro bueno se lee. Y **el mismo registro son los mismos bytes** en el fichero de la
 * tableta, en el WebSocket y en el fichero del PC, la cabecera también: con una sola conexión y ningún hueco, el PC
 * tiene una copia exacta y el SHA-256 lo demuestra (G746).
 *
 * - **Cabecera**: `LFZ1` en ASCII, un `u32` big-endian con la longitud *n* del JSON de formato (de 1 a 64 KiB) y esos
 *   *n* bytes en UTF-8 ([Lfz1Header]).
 * - **Registro**, big-endian: `u8 kind` ([KIND_CONFIG] o [KIND_FRAME]), `u8 flags` (bit 0, [FLAG_KEY_FRAME]; los demás
 *   a 0), `i64 ptsMicros`, `u32 length` (hasta 8 MiB), `u32 crc32` del payload y el payload: H.264 en Annex B.
 *
 * Al leer ([Lfz1Reader]), una cabecera inválida **es un error**; un registro incompleto o inválido no: ahí se para, y
 * lo que queda desde él es la **cola ignorada**, que deja un corte de luz. Lo que no se mira, a propósito, como en el
 * PC: el orden y el signo de los `ptsMicros`, que un registro de configuración traiga el bit 0 y lo que hay dentro del
 * H.264.
 */
object Lfz1 {
    /** Los 4 primeros bytes de todo fichero, en ASCII. */
    const val MAGIC = Lfz1Header.FORMAT

    /** La configuración del códec: SPS y PPS, con `ptsMicros` 0. */
    const val KIND_CONFIG = 1

    /** Un fotograma, con su `presentationTimeUs − PTS₀` (G719). */
    const val KIND_FRAME = 2

    /** El bit 0 de `flags`: fotograma clave. Desde uno se puede empezar a decodificar. */
    const val FLAG_KEY_FRAME = 1

    /** `LFZ1` y la longitud del JSON. */
    const val HEADER_PREFIX_BYTES = 8

    /** 64 KiB. */
    const val MAX_HEADER_JSON_BYTES = 64 * 1024

    /** `kind`, `flags`, `ptsMicros`, `length` y `crc32`. */
    const val RECORD_PREFIX_BYTES = 18

    /** 8 MiB: lo más que puede ocupar el payload de un registro. */
    const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024

    /**
     * La cabecera entera: `LFZ1`, la longitud y el JSON compacto, con las claves en el orden de [Lfz1Header] (contrato
     * de la capa B, §11). Lanza `IllegalArgumentException` si el JSON pasara de 64 KiB.
     */
    fun encodeHeader(header: Lfz1Header): ByteArray {
        val json = JSON.encodeToString(Lfz1Header.serializer(), header).toByteArray(StandardCharsets.UTF_8)
        require(json.size <= MAX_HEADER_JSON_BYTES) { "un JSON de formato de ${json.size} bytes pasa de 64 KiB" }
        return ByteBuffer.allocate(HEADER_PREFIX_BYTES + json.size)
            .put(MAGIC_BYTES)
            .putInt(json.size)
            .put(json)
            .array()
    }

    /**
     * Un registro entero, con el CRC-32 de su payload. Rechaza (`IllegalArgumentException`) lo que el lector no
     * aceptaría: otro `kind`, otros bits en `flags` o un payload de más de 8 MiB. Quien graba no escribe registros
     * vacíos, pero uno vacío es válido y se codifica.
     */
    fun encodeRecord(
        kind: Int,
        flags: Int,
        ptsMicros: Long,
        payload: ByteArray,
    ): ByteArray {
        require(isKnownKind(kind)) { "kind $kind: solo 1 (configuración) o 2 (fotograma)" }
        require(areKnownFlags(flags)) { "flags $flags: solo el bit 0, el de fotograma clave" }
        require(payload.size <= MAX_PAYLOAD_BYTES) { "un payload de ${payload.size} bytes pasa de 8 MiB" }
        return ByteBuffer.allocate(RECORD_PREFIX_BYTES + payload.size)
            .put(kind.toByte())
            .put(flags.toByte())
            .putLong(ptsMicros)
            .putInt(payload.size)
            .putInt(crc32(payload).toInt())
            .put(payload)
            .array()
    }

    /** El CRC-32 de IEEE 802.3, el de `java.util.zip.CRC32` y `zlib.crc32`, como `u32`. */
    fun crc32(payload: ByteArray): Long = CRC32().apply { update(payload) }.value

    /** El `kind` de un registro ya codificado, su primer byte; null si está vacío. */
    fun kindOf(record: ByteArray): Int? = record.firstOrNull()?.toUByte()?.toInt()

    /**
     * Recorre un `LFZ1` entero sin guardar sus fotogramas: es lo que `RecordingFiles.scan` hace con un fichero de la
     * tableta. Una cabecera inválida **no lanza** aquí, a diferencia de [Lfz1Reader]: da un [LfzScan] sin cabecera ni
     * fotogramas, con todo el fichero como cola ignorada, porque quien escanea quiere saber qué hay, no leerlo. Un
     * fallo de lectura de verdad (`IOException` que no es de formato) sí sube.
     */
    fun scan(input: InputStream): LfzScan {
        val counting = CountingInputStream(input)
        val reader = try {
            Lfz1Reader(counting)
        } catch (ignored: Lfz1FormatException) {
            null
        }
        return if (reader != null) {
            scanRecords(reader)
        } else {
            drain(counting)
            LfzScan(header = null, frames = 0, lastPtsMicros = null, tailBytesIgnored = counting.count)
        }
    }

    /**
     * El JSON de formato, comprobado como en el PC (`protocol.md` §1.2): UTF-8 válido, un objeto, los once campos con
     * su tipo JSON —un entero es un número sin parte decimal ni exponente que cabe en un `Int`, y un booleano no es un
     * entero— y las invariantes de [Lfz1Header]. Las claves que no se conocen se ignoran.
     *
     * **Los discos de la sesión** (capa C, contrato de la capa C1 §1), `barWeightKg` y `discs`, son opcionales: una
     * grabación de antes no los trae. Si están, con su tipo, como los demás ([acceptsOptionalFields]): uno mal escrito
     * es una cabecera inválida. Un `null` vale lo que si no estuviera, como en el lector del PC
     * (`pc/fuerza/fuerza/records.py`), que es también lo que escribe el PC cuando no los sabe.
     */
    internal fun decodeHeaderJson(bytes: ByteArray): Lfz1Header {
        val element = try {
            JSON.parseToJsonElement(strictUtf8(bytes))
        } catch (e: CharacterCodingException) {
            invalidHeader("el JSON de formato no es UTF-8 válido", e)
        } catch (e: SerializationException) {
            invalidHeader("el JSON de formato no se entiende: ${e.message}", e)
        }
        val fields = element as? JsonObject ?: invalidHeader("el JSON de formato no es un objeto")
        HEADER_FIELDS.forEach { (name, type) ->
            if (!type.accepts(fields[name])) invalidHeader("falta el campo $name, o no es ${type.label}")
        }
        acceptsOptionalFields(fields)?.let { invalidHeader(it) }
        return try {
            JSON.decodeFromJsonElement(Lfz1Header.serializer(), fields)
        } catch (e: IllegalArgumentException) {
            invalidHeader("la cabecera no vale: ${e.message}", e)
        }
    }

    internal fun isKnownKind(kind: Int): Boolean = kind == KIND_CONFIG || kind == KIND_FRAME

    internal fun areKnownFlags(flags: Int): Boolean = (flags and FLAG_KEY_FRAME.inv()) == 0

    private fun scanRecords(reader: Lfz1Reader): LfzScan {
        var frames = 0L
        var lastPtsMicros: Long? = null
        reader.records().filter { it.isFrame }.forEach { frame ->
            frames++
            lastPtsMicros = frame.ptsMicros
        }
        return LfzScan(reader.header, frames, lastPtsMicros, reader.tailBytesIgnored)
    }
}

/** Un registro leído y comprobado: su `kind`, sus `flags`, su instante y su payload. */
class Lfz1Record(
    val kind: Int,
    val flags: Int,
    val ptsMicros: Long,
    val payload: ByteArray,
) {
    val isConfig: Boolean
        get() = kind == Lfz1.KIND_CONFIG

    val isFrame: Boolean
        get() = kind == Lfz1.KIND_FRAME

    /** Solo un fotograma es clave: en un registro de configuración el bit 0 no significa nada (`protocol.md` §1.4). */
    val isKeyFrame: Boolean
        get() = isFrame && (flags and Lfz1.FLAG_KEY_FRAME) != 0

    /** Lo que ocupa codificado: los 18 bytes de delante y el payload. */
    val encodedSize: Long
        get() = Lfz1.RECORD_PREFIX_BYTES.toLong() + payload.size

    /** Sus bytes, los mismos que se leyeron. */
    fun encode(): ByteArray = Lfz1.encodeRecord(kind, flags, ptsMicros, payload)

    override fun equals(other: Any?): Boolean = other is Lfz1Record &&
        kind == other.kind &&
        flags == other.flags &&
        ptsMicros == other.ptsMicros &&
        payload.contentEquals(other.payload)

    override fun hashCode(): Int = Objects.hash(kind, flags, ptsMicros, payload.contentHashCode())

    override fun toString(): String =
        "Lfz1Record(kind=$kind, flags=$flags, ptsMicros=$ptsMicros, payload=${payload.size} bytes)"
}

/**
 * Lee un `LFZ1` de un flujo (`protocol.md` §1.4). La cabecera se lee al construirlo y, si no vale, lanza
 * [Lfz1FormatException]: no hay grabación que leer. Los registros salen de uno en uno con [next] hasta el final o
 * hasta el primero **incompleto o inválido** —quedan menos de 18 bytes, un `kind` o unas `flags` que no se conocen, una
 * longitud de más de 8 MiB, menos bytes de los que anuncia o un CRC que no cuadra—, y ahí se para: lo que queda desde
 * él se lee solo para contarlo, en [tailBytesIgnored]. Eso no es un error.
 *
 * No cierra el flujo: es de quien lo abrió.
 */
class Lfz1Reader(private val input: InputStream) {
    /** La cabecera del principio del flujo. */
    val header: Lfz1Header = readHeader(input)

    /** Si [next] ya dio su último registro. */
    var finished: Boolean = false
        private set

    /**
     * Los bytes que no se pudieron leer como registros, desde el primero malo hasta el final; 0 si el flujo acaba justo
     * tras un registro bueno. Vale desde que [next] devuelve null; antes, 0.
     */
    var tailBytesIgnored: Long = 0
        private set

    /** El siguiente registro bueno, o null si ya no hay: el final del flujo o el primer registro malo. */
    fun next(): Lfz1Record? {
        if (finished) return null
        return when (val attempt = attempt()) {
            is Attempt.Valid -> attempt.record
            is Attempt.Stop -> {
                finished = true
                tailBytesIgnored = attempt.consumed + drain(input)
                null
            }
        }
    }

    /** Los registros que quedan, de uno en uno; al acabar, [tailBytesIgnored] dice cuánto se quedó fuera. */
    fun records(): Sequence<Lfz1Record> = generateSequence { next() }

    private fun attempt(): Attempt {
        val prefixBytes = readUpTo(input, Lfz1.RECORD_PREFIX_BYTES)
        val prefix = RecordPrefix.of(prefixBytes)
        val payload = prefix?.takeIf { it.isPlausible }?.let { readUpTo(input, it.length.toInt()) }
        return when {
            prefix == null || payload == null -> Attempt.Stop(prefixBytes.size.toLong())
            payload.size.toLong() != prefix.length || Lfz1.crc32(payload) != prefix.crc32 ->
                Attempt.Stop(prefixBytes.size.toLong() + payload.size)
            else -> Attempt.Valid(Lfz1Record(prefix.kind, prefix.flags, prefix.ptsMicros, payload))
        }
    }

    private sealed interface Attempt {
        class Valid(val record: Lfz1Record) : Attempt

        /** El registro se corta o no vale; [consumed] son los bytes suyos ya leídos, que van a la cola. */
        class Stop(val consumed: Long) : Attempt
    }
}

/** El fichero o el mensaje no tiene una cabecera `LFZ1` válida: no hay grabación que leer. */
class Lfz1FormatException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/** El tipo JSON de cada campo de la cabecera (`protocol.md` §1.2), para comprobarlo como lo comprueba el PC. */
internal enum class HeaderFieldType(val label: String) {
    TEXT("texto"),
    INTEGER("un entero de 32 bits"),
    BOOLEAN("un booleano"),
    ;

    fun accepts(element: JsonElement?): Boolean {
        val primitive = element as? JsonPrimitive
        return when {
            primitive == null -> false
            this == TEXT -> primitive.isString
            primitive.isString -> false
            this == INTEGER -> INTEGER_FORM.matches(primitive.content) && primitive.content.toIntOrNull() != null
            else -> primitive.content == "true" || primitive.content == "false"
        }
    }
}

/**
 * Los once campos de la cabecera con su tipo, en el orden en que se escriben. Repite la lista de [Lfz1Header] porque el
 * lector la necesita sin depender de cómo se serialice cada tipo; un test comprueba que las dos dicen lo mismo.
 */
internal val HEADER_FIELDS: Map<String, HeaderFieldType> = linkedMapOf(
    "format" to HeaderFieldType.TEXT,
    "sessionId" to HeaderFieldType.TEXT,
    "codec" to HeaderFieldType.TEXT,
    "widthPx" to HeaderFieldType.INTEGER,
    "heightPx" to HeaderFieldType.INTEGER,
    "rotationDegrees" to HeaderFieldType.INTEGER,
    "mirrored" to HeaderFieldType.BOOLEAN,
    "fps" to HeaderFieldType.INTEGER,
    "bitrateBps" to HeaderFieldType.INTEGER,
    "lens" to HeaderFieldType.TEXT,
    "startedAt" to HeaderFieldType.TEXT,
)

/** El peso de la barra en la cabecera, opcional (contrato de la capa C1 §1): un número. */
internal const val BAR_WEIGHT_FIELD = "barWeightKg"

/** El inventario de discos en la cabecera, opcional (contrato de la capa C1 §1): una lista de objetos. */
internal const val DISCS_FIELD = "discs"

/**
 * Las claves de cada disco de [DISCS_FIELD], en el orden en que se escriben, y si admiten `null`: el peso es un número,
 * el recuento un entero, y el color, el diámetro y el grosor, enteros o `null` —lo que no se ha medido—.
 */
internal val DISC_FIELDS: Map<String, Boolean> = linkedMapOf(
    "weightKg" to false,
    "count" to false,
    "colorArgb" to true,
    "diameterMm" to true,
    "thicknessMm" to true,
)

/**
 * Por qué [BAR_WEIGHT_FIELD] o [DISCS_FIELD] no valen, si están; null si faltan, son `null` o tienen su tipo. Un disco
 * al que le falta una de sus claves, o la trae con otro tipo, invalida la cabecera entera, como en el PC; las claves de
 * un disco que no se conocen se ignoran, como las de la cabecera.
 */
private fun acceptsOptionalFields(fields: JsonObject): String? {
    val barWeight = fields[BAR_WEIGHT_FIELD]?.takeIf { it !is JsonNull }
    val discs = fields[DISCS_FIELD]?.takeIf { it !is JsonNull }
    return when {
        barWeight != null && !isJsonNumber(barWeight) -> "el campo $BAR_WEIGHT_FIELD no es un número"
        discs != null && discs !is JsonArray -> "el campo $DISCS_FIELD no es una lista"
        discs is JsonArray && !discs.all(::isDisc) -> "algún disco de $DISCS_FIELD no tiene sus cinco claves bien"
        else -> null
    }
}

/** Un disco de la cabecera: un objeto con las cinco claves de [DISC_FIELDS], cada una con su tipo. */
private fun isDisc(element: JsonElement): Boolean {
    val disc = element as? JsonObject ?: return false
    return DISC_FIELDS.all { (name, nullable) ->
        val value = disc[name]
        when {
            value == null -> false
            value is JsonNull -> nullable
            name == "weightKg" -> isJsonNumber(value)
            else -> HeaderFieldType.INTEGER.accepts(value)
        }
    }
}

/**
 * Un número de JSON, finito, sin comillas: ni un texto, ni un booleano, ni `null`. Lo escrito tal cual, mirado con la
 * gramática de JSON: kotlinx.serialization lee como literal cualquier palabra sin comillas, `NaN` incluido.
 */
private fun isJsonNumber(element: JsonElement): Boolean {
    val primitive = element as? JsonPrimitive ?: return false
    return !primitive.isString &&
        primitive !is JsonNull &&
        JSON_NUMBER_FORM.matches(primitive.content) &&
        primitive.content.toDoubleOrNull()?.isFinite() == true
}

/** Los 18 bytes de delante de un registro, ya separados. */
private class RecordPrefix(
    val kind: Int,
    val flags: Int,
    val ptsMicros: Long,
    val length: Long,
    val crc32: Long,
) {
    /** Lo que se puede saber sin leer el payload: un `kind` y unas `flags` conocidos y una longitud posible. */
    val isPlausible: Boolean
        get() = Lfz1.isKnownKind(kind) && Lfz1.areKnownFlags(flags) && length <= Lfz1.MAX_PAYLOAD_BYTES

    companion object {
        /** null si no llegan los 18 bytes: un registro cortado, o el final limpio del flujo. */
        fun of(bytes: ByteArray): RecordPrefix? {
            if (bytes.size < Lfz1.RECORD_PREFIX_BYTES) return null
            val buffer = ByteBuffer.wrap(bytes)
            val kind = buffer.get().toUByte().toInt()
            val flags = buffer.get().toUByte().toInt()
            val ptsMicros = buffer.long
            val length = buffer.int.toUInt().toLong()
            val crc32 = buffer.int.toUInt().toLong()
            return RecordPrefix(kind, flags, ptsMicros, length, crc32)
        }
    }
}

/** Cuenta lo que se lee: [Lfz1.scan] lo necesita para decir cuánto ocupa la cola de un fichero sin cabecera válida. */
private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    var count: Long = 0
        private set

    override fun read(): Int = super.read().also { if (it >= 0) count++ }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int = super.read(b, off, len).also { if (it > 0) count += it }

    override fun skip(n: Long): Long = super.skip(n).also { count += it }
}

/**
 * Hasta [count] bytes de [input], menos solo si el flujo se acaba antes. Es `InputStream.readNBytes`, escrito a mano:
 * ese método —y `transferTo` y `OutputStream.nullOutputStream`— solo existe en Android desde la API 33, y este código
 * corre en la tableta con la app de `minSdk` 26. `:domain` compila contra el JDK y ninguna comprobación de Android
 * mira este módulo, así que el fallo solo saldría en un aparato viejo, al leer una grabación.
 */
private fun readUpTo(
    input: InputStream,
    count: Int,
): ByteArray {
    val buffer = ByteArray(count)
    var filled = 0
    while (filled < count) {
        val read = input.read(buffer, filled, count - filled)
        if (read < 0) break
        filled += read
    }
    return if (filled == count) buffer else buffer.copyOf(filled)
}

/** Lee [input] hasta el final sin guardar nada y dice cuántos bytes había (`transferTo` a la nada, ver [readUpTo]). */
private fun drain(input: InputStream): Long {
    val buffer = ByteArray(DRAIN_BUFFER_BYTES)
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return total
        total += read
    }
}

private const val DRAIN_BUFFER_BYTES = 64 * 1024

private fun readHeader(input: InputStream): Lfz1Header {
    val prefix = readUpTo(input, Lfz1.HEADER_PREFIX_BYTES)
    headerCheck(prefix.size == Lfz1.HEADER_PREFIX_BYTES) { "la cabecera se corta: ${prefix.size} de sus 8 bytes" }
    headerCheck(prefix.copyOf(MAGIC_BYTES.size).contentEquals(MAGIC_BYTES)) { "no empieza por ${Lfz1.MAGIC}" }
    val length = ByteBuffer.wrap(prefix).getInt(MAGIC_BYTES.size).toUInt().toLong()
    headerCheck(length >= 1 && length <= Lfz1.MAX_HEADER_JSON_BYTES) {
        "el JSON de formato anuncia $length bytes: tiene que tener de 1 a ${Lfz1.MAX_HEADER_JSON_BYTES}"
    }
    val json = readUpTo(input, length.toInt())
    headerCheck(json.size.toLong() == length) { "el JSON de formato anuncia $length bytes y solo hay ${json.size}" }
    return Lfz1.decodeHeaderJson(json)
}

private inline fun headerCheck(
    condition: Boolean,
    reason: () -> String,
) {
    if (!condition) invalidHeader(reason())
}

private fun invalidHeader(
    reason: String,
    cause: Throwable? = null,
): Nothing = throw Lfz1FormatException(reason, cause)

/** UTF-8 que no se arregla: una secuencia mala es una cabecera inválida, como en Python, y no un `�` callado. */
private fun strictUtf8(bytes: ByteArray): String = StandardCharsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes))
    .toString()

private val MAGIC_BYTES: ByteArray = Lfz1.MAGIC.toByteArray(StandardCharsets.US_ASCII)

/** Un número JSON entero: sin parte decimal, sin exponente y sin ceros delante. */
private val INTEGER_FORM = Regex("-?(0|[1-9][0-9]*)")

/** Un número JSON cualquiera, tal como lo escribe su gramática: `NaN` o `Infinity` no lo son. */
private val JSON_NUMBER_FORM = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

private val JSON = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}
