package app.lectio.qgen.remote

/**
 * Las semillas del modelo (docs/10 §146, D20 del contrato de la fase 9): la del muestreo de cada llamada
 * (`options.seed`) y la del barajado de las opciones en la verificación de la clave.
 *
 * Nada de aleatoriedad sin semilla (CLAUDE.md), y esta **no necesita columna**: sale de lo que la fila de
 * la cola ya guarda —el hash del segmento, el nivel y los intentos gastados— más la posición de la
 * pregunta, así que se reconstruye cuando haga falta. El intento entra para que un reintento no repita
 * exactamente la salida mala que lo provocó.
 *
 * FNV-1a de 32 bits sobre el UTF-8 de cada parte (`toString()`, así que un enum entra por su nombre), con
 * un separador entre partes para que `("ab", "c")` y `("a", "bc")` no den lo mismo. Siempre positiva:
 * para llama.cpp, que es lo que corre debajo de Ollama, −1 significa «al azar».
 */
internal object Seeds {

    fun of(vararg parts: Any): Int {
        var hash = OFFSET_BASIS
        parts.forEachIndexed { index, part ->
            if (index > 0) hash = mix(hash, SEPARATOR)
            part.toString().encodeToByteArray().forEach { byte -> hash = mix(hash, byte.toInt() and BYTE_MASK) }
        }
        return hash and Int.MAX_VALUE
    }

    /** Un paso de FNV-1a: xor con el octeto y producto por el primo, con el desbordamiento de `Int`. */
    private fun mix(
        hash: Int,
        octet: Int,
    ): Int = (hash xor octet) * PRIME

    /** 0x811C9DC5, la base de FNV-1a de 32 bits, leída como `Int` con signo. */
    private const val OFFSET_BASIS = -2_128_831_035

    /** 0x01000193, el primo de FNV de 32 bits. */
    private const val PRIME = 16_777_619

    /** El separador de unidades de ASCII: no aparece en ningún hash ni en ningún nombre. */
    private const val SEPARATOR = 0x1F

    private const val BYTE_MASK = 0xFF
}
