package app.lectio.domain

import java.security.MessageDigest

/**
 * El hash de contenido de docs/03 §2.1: SHA-256 del texto en UTF-8, en hexadecimal y minúsculas. Lo
 * llevan el texto (`contentHash`, que evita duplicados al reimportar, docs/05 §6) y cada segmento
 * (la caché de preguntas, docs/06 §1). Un solo sitio, para que los dos se calculen igual.
 */
internal object ContentHash {
    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and BYTE_MASK
            out.append(HEX[v ushr NIBBLE]).append(HEX[v and NIBBLE_MASK])
        }
        return out.toString()
    }

    private const val HEX = "0123456789abcdef"
    private const val BYTE_MASK = 0xFF
    private const val NIBBLE = 4
    private const val NIBBLE_MASK = 0x0F
}
