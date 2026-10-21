package app.lectio.core.model

/**
 * Las cuatro familias de modo del controlador adaptativo (docs/10 §92b). Un bucket por cada
 * combinación de modo y género serían 10 × 10 = 100, casi todos vacíos, y con menos de 8
 * observaciones un bucket no ajusta curva (docs/04 §6.3): agrupados por cómo se lee son 4 × 4 = 16,
 * y cada uno reúne lo que se parece en lo que el lector hace con los ojos.
 *
 * Los nombres se guardan tal cual en `adaptive_state` y `adaptive_update` (docs/03 §2.7): renombrar
 * una constante invalida lo ya escrito, así que se añade al final y no se reordena.
 */
enum class ModeFamily {
    /** Una palabra cada vez, en posición fija: [ReadingMode.RSVP] y [ReadingMode.RSVP_ORP]. */
    WORD_BY_WORD,

    /** Grupos de palabras como unidad: [ReadingMode.CHUNKED]. */
    CHUNKED,

    /**
     * Texto sobre página con un ritmo impuesto desde fuera: las zonas de [ReadingMode.GUIDED_FIXATIONS]
     * y el marcapasos de [ReadingMode.CONVENTIONAL_PACED].
     */
    PACED_PAGE,

    /** Texto sobre página al ritmo del lector: [ReadingMode.CONVENTIONAL] y [ReadingMode.SPEED_TEST]. */
    FREE_PAGE,
    ;

    companion object {
        /**
         * La familia de un modo, o null si el modo no lee un texto con un ritmo propio y por tanto no
         * tiene bucket: el ejercicio de campo visual, la prueba de comprensión sobre un texto ya leído,
         * la exploración declarada y [ReadingMode.ADAPTIVE], que es la sesión compuesta y cuyos bloques
         * llevan cada uno su modo. Y [ReadingMode.COMFORT] (fase 11, G576): lee un texto, pero a gusto y
         * fuera de la medida, así que no es una observación del adaptativo y no tiene bucket que mover.
         *
         * El `when` es exhaustivo a propósito: un modo nuevo no compila hasta que diga su familia, y
         * `AdaptiveFamiliesTest` comprueba además que la tabla cubre todos los valores.
         */
        fun of(mode: ReadingMode): ModeFamily? = when (mode) {
            ReadingMode.RSVP, ReadingMode.RSVP_ORP -> WORD_BY_WORD
            ReadingMode.CHUNKED -> CHUNKED
            ReadingMode.GUIDED_FIXATIONS, ReadingMode.CONVENTIONAL_PACED -> PACED_PAGE
            ReadingMode.CONVENTIONAL, ReadingMode.SPEED_TEST -> FREE_PAGE
            ReadingMode.PERIPHERAL_DRILL,
            ReadingMode.COMPREHENSION_TEST,
            ReadingMode.ADAPTIVE,
            ReadingMode.SKIMMING,
            ReadingMode.COMFORT,
            -> null
        }
    }
}
