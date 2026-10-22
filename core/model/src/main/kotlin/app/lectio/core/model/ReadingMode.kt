package app.lectio.core.model

/**
 * Los diez modos de presentación (docs/03 §2.2, docs/07 §3), más los dos que se añadieron después al
 * final: [CONVENTIONAL_PACED] (fase 4) y [COMFORT] (fase 11).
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

    /**
     * La lectura en páginas del **lector cómodo** (fase 11, G576): un libro propio leído a gusto, con
     * la letra, el tema y los márgenes que el lector elige, y **fuera de la medida**. No es
     * [CONVENTIONAL] aunque también sea texto sobre página: el modo 1 es la condición de control de los
     * experimentos, con la letra fija de [PagedText] y su cronómetro, y una lectura cómoda mezclada con
     * él ensuciaría justo la comparación que existe para medir.
     *
     * Por eso no tiene familia del adaptativo ([ModeFamily.of] devuelve null), y las puertas de G577 y
     * G578 (docs/09 §19) dejan sus sesiones fuera del análisis, de las estadísticas, de los totales del
     * perfil y del calendario de transferencia; sí cuentan para el marcador del libro y los trozos
     * leídos. Su paso es de texto real ([SessionStepRecord.kindFor]). Va al final del enum, como
     * [CONVENTIONAL_PACED], porque los nombres se guardan tal cual.
     */
    COMFORT,
}
