package app.lectio.core.model

/**
 * El papel de una sesión para el controlador adaptativo (docs/04 §6.5). Es un papel y no un modo ni
 * un origen: un sondeo se lee con el mismo modo que la sesión corriente y lo planifica el mismo
 * programa; lo que cambia es la velocidad a la que va y el peso con que su observación entra en el
 * bucket.
 *
 * Se guarda **por su nombre** en `session.role`, como `text.reservedFor` guarda el suyo (docs/03
 * §2.3): el campo es un `String`, porque las filas anteriores a la v6 de la base no lo registraron
 * y llevan el centinela [NOT_RECORDED], que ningún valor del enum representa a propósito. Para
 * decidir si una sesión fue sondeo, [NOT_RECORDED] y [STANDARD] se tratan igual —ninguna de las dos
 * lo fue: el sondeo no existía antes de la v6—, pero la fila sigue diciendo que no se preguntó.
 */
enum class SessionRole {
    /** Una sesión de entrenamiento corriente: su observación entra en el bucket con peso normal. */
    STANDARD,

    /**
     * Un sondeo: un bloque corto al 115 % de la velocidad sostenible, una de cada cinco sesiones,
     * para comprobar si el techo se movió sin que se notara (docs/04 §6.5).
     */
    PROBE,
    ;

    companion object {
        /**
         * Lo que dice `session.role` en una fila anterior a la v6, que no lo guardó. Es el mismo
         * centinela que `reservedFor` (`ImportProvenance.UNKNOWN`), por la misma razón: deducir
         * `STANDARD` y escribirlo sería afirmar algo que aquella versión no midió.
         */
        const val NOT_RECORDED = "UNKNOWN"

        /** El papel guardado, o null si la fila no lo registró ([NOT_RECORDED]). */
        fun of(stored: String): SessionRole? = entries.firstOrNull { it.name == stored }
    }
}
