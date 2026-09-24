package app.lectio.core.model

/**
 * Las cuatro familias de género del controlador adaptativo (docs/10 §92b), la otra mitad de los 16
 * buckets de [ModeFamily]. Cada familia reúne los géneros que se leen con la misma clase de
 * esfuerzo: contar, explicar, argumentar o un léxico propio.
 *
 * Los nombres se guardan tal cual en `adaptive_state` y `adaptive_update` (docs/03 §2.7): se añade al
 * final y no se reordena.
 */
enum class GenreFamily {
    /** [TextGenre.NARRATIVA_SENCILLA] y [TextGenre.LITERATURA]. */
    NARRATIVE,

    /** [TextGenre.DIVULGACION] y [TextGenre.NOTICIAS]. */
    INFORMATIVE,

    /** [TextGenre.ENSAYO] y [TextGenre.FILOSOFIA]. */
    ARGUMENTATIVE,

    /** [TextGenre.ACADEMICO], [TextGenre.TECNICO], [TextGenre.CIENTIFICO] y [TextGenre.JURIDICO]. */
    SPECIALIZED,
    ;

    companion object {
        /**
         * La familia de un género. Todo género tiene una: un texto siempre se lee con alguna clase de
         * esfuerzo. El `when` es exhaustivo a propósito, y `AdaptiveFamiliesTest` comprueba que la
         * tabla cubre todos los valores.
         */
        fun of(genre: TextGenre): GenreFamily = when (genre) {
            TextGenre.NARRATIVA_SENCILLA, TextGenre.LITERATURA -> NARRATIVE
            TextGenre.DIVULGACION, TextGenre.NOTICIAS -> INFORMATIVE
            TextGenre.ENSAYO, TextGenre.FILOSOFIA -> ARGUMENTATIVE
            TextGenre.ACADEMICO, TextGenre.TECNICO, TextGenre.CIENTIFICO, TextGenre.JURIDICO -> SPECIALIZED
        }
    }
}
