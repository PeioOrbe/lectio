package app.lectio.data.strength.camera

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/*
 * El SHA-256 de las grabaciones, en la forma de `pc/fuerza/protocol.md`: 64 dígitos hexadecimales en minúscula. Lo
 * calculan el fichero según se escribe ([RecordingWriter]) y la lectura de uno entero (`FileRecordingFiles.sha256`),
 * y los dos tienen que dar la misma cadena para que el `ack` final del PC y la subida se puedan comparar (G803, G804).
 */

/** Los bytes en hexadecimal y minúscula, dos dígitos por byte. */
internal fun ByteArray.toLowerHex(): String {
    val out = StringBuilder(size * 2)
    for (byte in this) {
        val value = byte.toInt() and BYTE_MASK
        out.append(HEX_DIGITS[value ushr NIBBLE_BITS]).append(HEX_DIGITS[value and NIBBLE_MASK])
    }
    return out.toString()
}

/** El SHA-256 de todo [input], leído en trozos: una grabación son gigas y no cabe en memoria. No lo cierra. */
@Throws(IOException::class)
internal fun sha256Of(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(READ_BUFFER_BYTES)
    var read = input.read(buffer)
    while (read >= 0) {
        digest.update(buffer, 0, read)
        read = input.read(buffer)
    }
    return digest.digest().toLowerHex()
}

private const val HEX_DIGITS = "0123456789abcdef"
private const val BYTE_MASK = 0xFF
private const val NIBBLE_BITS = 4
private const val NIBBLE_MASK = 0x0F

/** 64 KiB: lo bastante para leer un fichero grande sin una llamada por cada pocos bytes. */
private const val READ_BUFFER_BYTES = 64 * 1024
