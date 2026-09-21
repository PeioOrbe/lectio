package app.lectio.core.model

/**
 * Los diez modos de presentación (docs/03 §2.2, docs/07 §3).
 *
 * Los nombres se guardan tal cual en la base de datos y en las exportaciones: renombrar una
 * constante invalida los datos históricos, así que se añade al final y no se reordena.
 */
enum class ReadingMode {
    /** Modo 1. Texto normal cronometrado; es la condición de control de los experimentos. */
    CONVENTIONAL,

    /** Modo 2. Presentación serial de una palabra en posición fija. */
    RSVP,

    /** Modo 3. RSVP con la palabra anclada en el punto que estima el algoritmo de ORP. */
    RSVP_ORP,

    /** Modo 4. Grupos de palabras contiguas presentados como una sola unidad. */
    CHUNKED,

    /** Modo 5. Texto real con dos o tres zonas de fijación resaltadas por línea. */
    GUIDED_FIXATIONS,

    /** Modo 6. Ejercicio de campo visual: material fuera del centro de fijación. */
    PERIPHERAL_DRILL,

    /** Modo 7. Prueba de velocidad sin preguntas. */
    SPEED_TEST,

    /** Modo 8. Prueba de comprensión sobre un texto ya leído. */
    COMPREHENSION_TEST,

    /** Modo 9. El controlador adaptativo elige la velocidad bloque a bloque (docs/04 §6). */
    ADAPTIVE,

    /** Modo 10. Exploración declarada: se lee en diagonal y se dice que es eso (docs/01 §3). */
    SKIMMING,

    /**
     * Lectura convencional **con marcapasos**: el texto no se mueve y un resalte avanza al WPM
     * objetivo, que el lector puede seguir o ignorar (docs/07 §2.4, docs/10 §55b).
     *
     * Es un modo propio y no un ajuste de [CONVENTIONAL] por decisión de docs/10 §54d: una sesión
     * de control con marcapasos **no es** una sesión de control, y tenerlas bajo el mismo modo
     * obligaría a filtrar por la configuración congelada en cada consulta del análisis. Va al
     * final del enum porque los nombres se guardan tal cual y reordenar invalida lo ya escrito.
     */
    CONVENTIONAL_PACED,
}
