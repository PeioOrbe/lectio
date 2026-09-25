package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * `java.time.Instant` como texto ISO-8601 en UTC (`2026-09-24T18:00:00Z`).
 *
 * Hace falta porque `Instant` no es de kotlinx y los registros del modelo lo usan en todas partes.
 * Va **como texto y no como número de milisegundos** por dos razones, y las dos son del volcado de
 * `lectio-full.json` (docs/03 §5): un fichero de copia de seguridad se abre y se lee a mano cuando
 * algo ha ido mal, y `1790000000000` no dice nada; y `Instant` guarda nanosegundos, que un
 * `toEpochMilli` perdería sin avisar. La cadena los conserva.
 *
 * El formato es el de `Instant.toString()`, que es el mismo que el de los CSV del paquete de
 * investigación: los dos ficheros se pueden cruzar sin convertir nada.
 */
object InstantSerializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("app.lectio.core.model.Instant", PrimitiveKind.STRING)

    override fun serialize(
        encoder: Encoder,
        value: Instant,
    ) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())
}
