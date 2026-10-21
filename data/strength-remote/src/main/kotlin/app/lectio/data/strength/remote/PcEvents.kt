package app.lectio.data.strength.remote

import app.lectio.core.model.StrengthExercise
import app.lectio.domain.strength.PcEvent
import app.lectio.engine.strength.LoadAlternative
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.PreviousReading
import app.lectio.engine.strength.RepObservation
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Los cuatro eventos del detector (`pc/fuerza/protocol.md` §3.4, G813) en los tipos del motor: `analyzer`, `rep` con
 * los campos de `RepObservation`, `load` con los de `LoadReading` y `progress`, **con los mismos nombres**. La entrada
 * es [pcEventOf] (`PcMessages.kt`); aquí, cómo se lee cada campo.
 *
 * **A mano y no con kotlinx.serialization**, a propósito: su decodificador acepta un número entre comillas donde va un
 * número, un `"true"` —o un `TRUE`— donde va un booleano y un `12e6` donde va un entero, y el protocolo dice que todo
 * eso es otro tipo (§1.2 y §3.4). Aquí cada campo se mira con su tipo exacto, como lo mira la validación del modo de
 * prueba en el PC (`pc/fuerza/fuerza/replay.py`), y lo que no lo cumple lanza `IllegalArgumentException`, igual que los
 * `require` de los constructores del motor. Las dos cosas acaban en [PcEvent.Malformed]: la sesión no lo usa y ya no
 * puede quedar definitiva con lo que se vio en vivo (contrato de la capa D, §1). Decidir eso no es de aquí.
 *
 * **Los tres campos de la lectura por el grosor** (capa C2a: `method`, `alternatives` y `previous`) son la excepción a
 * «un campo que falta es malformado»: ausentes valen null o una lista vacía, como en la cabecera, porque los guiones de
 * antes no los traen. La lista de sus malformaciones es **una sola** (`protocol.md` §3.1) y se reparte sin solaparse:
 * aquí, los tipos —reglas 1 a 3—; en los constructores de `LoadReading`, `LoadAlternative` y `PreviousReading`, los
 * valores —reglas 4 a 12—. Ninguna regla de más ni de menos en ningún sitio.
 */

private const val TYPE_ANALYZER = "analyzer"
private const val TYPE_REP = "rep"
private const val TYPE_LOAD = "load"
private const val TYPE_PROGRESS = "progress"

/** Un entero de JSON (`protocol.md` §1.2): sin parte decimal ni exponente, y sin `+` ni ceros delante. */
private val JSON_INTEGER = Regex("""-?(0|[1-9]\d*)""")

/** Un número de JSON, tal como lo escribe su gramática: `NaN` o `Infinity` no lo son, aunque Python los escriba. */
private val JSON_NUMBER = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")

/**
 * El evento del detector [type] que dice [message]; [PcEvent.Malformed] si no lo dice con sus tipos exactos o el motor
 * no lo admite; null si [type] no es ninguno de los cuatro.
 */
internal fun eventOf(
    type: String,
    message: JsonObject,
): PcEvent? {
    val fields = EventFields(message)
    return try {
        when (type) {
            TYPE_ANALYZER -> PcEvent.Analyzer(id = fields.text("id"), thresholdsHash = fields.text("thresholdsHash"))
            TYPE_REP -> PcEvent.Rep(fields.rep())
            TYPE_LOAD -> PcEvent.Load(fields.load())
            TYPE_PROGRESS -> PcEvent.Progress(analyzedUpToMicros = fields.micros("analyzedUpToMicros"))
            else -> null
        }
    } catch (ignored: IllegalArgumentException) {
        PcEvent.Malformed(type)
    }
}

/**
 * Un instante del vídeo suelto, como los de los eventos (`protocol.md` §3.4): un entero de 64 bits sin comillas,
 * decimales ni exponente; null si falta o no lo es. Lo usa también la respuesta del análisis (`PcAnalysis.kt`).
 */
internal fun microsOf(element: JsonElement?): Long? = element?.integer()

/** Una rep (`protocol.md` §3.4); el constructor rechaza un giro fuera de su rep y una confianza fuera de 0..1. */
private fun EventFields.rep(): RepObservation = RepObservation(
    startMicros = micros("startMicros"),
    turnMicros = micros("turnMicros"),
    endMicros = micros("endMicros"),
    exercise = exercise("exercise"),
    exerciseConfidence = number("exerciseConfidence"),
    confidence = number("confidence"),
    bottomReached = optionalFlag("bottomReached"),
    topReached = optionalFlag("topReached"),
    meanConcentricVelocityCmPerS = optionalNumber("meanConcentricVelocityCmPerS"),
    rangeOfMotionCm = optionalNumber("rangeOfMotionCm"),
)

/**
 * Una lectura de los discos (`protocol.md` §3.4). Los constructores del motor rechazan un disco que no pesa, una
 * confianza mala y lo que §3.1 dice malformado en los valores de los tres campos de la lectura por el grosor.
 *
 * Esos tres, con sus tipos (§3.1, reglas 1 a 3): `method`, un texto; `alternatives`, una lista de objetos, cada uno con
 * `leftKg` y `rightKg` —listas de números, nunca `null`— y `probability`, un número; y `previous`, un objeto con
 * `atMicros`, un entero, y `sameConfidence`, un número. Ausentes o `null`, nada.
 */
private fun EventFields.load(): LoadReading = LoadReading(
    atMicros = micros("atMicros"),
    leftKg = discs("leftKg"),
    rightKg = discs("rightKg"),
    confidence = number("confidence"),
    referenceCardVisible = flag("referenceCardVisible"),
    method = optional("method") { it.string() },
    alternatives = optional("alternatives") { value ->
        (value as? JsonArray)?.map { element ->
            val alternative = EventFields((element as? JsonObject) ?: malformed("alternatives"))
            LoadAlternative(
                leftKg = alternative.discs("leftKg") ?: malformed("leftKg"),
                rightKg = alternative.discs("rightKg") ?: malformed("rightKg"),
                probability = alternative.number("probability"),
            )
        }
    }.orEmpty(),
    previous = optional("previous") { value ->
        (value as? JsonObject)?.let(::EventFields)?.let { previous ->
            PreviousReading(atMicros = previous.micros("atMicros"), sameConfidence = previous.number("sameConfidence"))
        }
    },
)

/**
 * Los campos de un evento, cada uno con su tipo exacto (`protocol.md` §3.4); el primero que no lo tiene lanza. **Un
 * campo que falta no es un campo nulo**: los que admiten `null` tienen que traerlo escrito, como pide el protocolo.
 */
@Suppress("TooManyFunctions") // un lector por tipo de campo del protocolo, y uno para los que pueden faltar (§3.1)
private class EventFields(private val message: JsonObject) {
    /** Un texto que no está vacío. */
    fun text(key: String): String = present(key).string()?.takeIf { it.isNotEmpty() } ?: malformed(key)

    /** Un instante del vídeo, un entero de 64 bits: el `Long` de los `…Micros`. */
    fun micros(key: String): Long = present(key).integer() ?: malformed(key)

    /** Un número finito. Si es una confianza, su rango lo mira el constructor del motor. */
    fun number(key: String): Double = present(key).finite() ?: malformed(key)

    /** Un número finito o `null`, sin medir. */
    fun optionalNumber(key: String): Double? = nullable(key) { it.finite() }

    fun flag(key: String): Boolean = present(key).boolean() ?: malformed(key)

    /** Un booleano o `null`, sin medir. */
    fun optionalFlag(key: String): Boolean? = nullable(key) { it.boolean() }

    /** Uno de los tres ejercicios por su nombre exacto, o `null` si la postura no encaja en ninguno. */
    fun exercise(key: String): StrengthExercise? = nullable(key) { value ->
        value.string()?.let { name -> StrengthExercise.entries.firstOrNull { it.name == name } }
    }

    /**
     * Los discos de un lado, de dentro afuera: una lista de números finitos —vacía, sin discos—, o `null` si ese lado
     * no se pudo leer. Que cada uno pese algo lo mira el constructor de `LoadReading`.
     */
    fun discs(key: String): List<Double>? = nullable(key) { value ->
        (value as? JsonArray)?.map { disc -> disc.finite() ?: malformed(key) }
    }

    private fun present(key: String): JsonElement = message[key] ?: malformed(key)

    /** `null` si el campo es `null`; si no, lo que [read] lea de él, que tiene que ser algo. */
    private inline fun <T : Any> nullable(
        key: String,
        read: (JsonElement) -> T?,
    ): T? = present(key).let { value -> if (value is JsonNull) null else read(value) ?: malformed(key) }

    /**
     * Como [nullable], pero **un campo que falta también es null**: solo para los tres campos de la lectura por el
     * grosor, que los guiones de antes no traen (§3.1).
     */
    fun <T : Any> optional(
        key: String,
        read: (JsonElement) -> T?,
    ): T? = message[key]?.let { value -> if (value is JsonNull) null else read(value) ?: malformed(key) }
}

/** Un campo que falta o que no es de su tipo: el evento entero es [PcEvent.Malformed]. */
private fun malformed(key: String): Nothing = throw IllegalArgumentException("$key falta o no es de su tipo")

/** Un texto entre comillas; ni un número, ni un booleano, ni `null`. */
private fun JsonElement.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * Lo escrito sin comillas: un número, `true` o `false`; null si es un texto o `null`. Es tal cual estaba en el mensaje,
 * sin validar: kotlinx.serialization lee como literal cualquier palabra sin comillas, `NaN` o `1e400` incluidos.
 */
private fun JsonElement.literal(): String? =
    (this as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.content

private fun JsonElement.integer(): Long? = literal()?.takeIf { JSON_INTEGER.matches(it) }?.toLongOrNull()

/** Un número que no es finito —`1e400` se lee como infinito— no es un número del protocolo (§3.4). */
private fun JsonElement.finite(): Double? =
    literal()?.takeIf { JSON_NUMBER.matches(it) }?.toDoubleOrNull()?.takeIf { it.isFinite() }

private fun JsonElement.boolean(): Boolean? = literal()?.toBooleanStrictOrNull()
