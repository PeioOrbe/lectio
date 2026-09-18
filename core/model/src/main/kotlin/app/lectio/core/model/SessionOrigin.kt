package app.lectio.core.model

/**
 * Por qué existe una sesión (docs/03 §2.3). Separa lo que cuenta de lo que no: las sesiones
 * libres sirven para entrenar y para probar la app, pero no entran en las series que se
 * analizan, y las de experimento y línea base solo usan preguntas del corpus curado
 * (CLAUDE.md, regla 8).
 */
enum class SessionOrigin {
    /** El usuario eligió texto, modo y velocidad por su cuenta. */
    FREE,

    /** La sesión la planificó el programa del nivel en curso (docs/07 §6). */
    LEVEL_PROGRAM,

    /** Sesión de una condición experimental, con su contrapeso y su preregistro (docs/08 §3). */
    EXPERIMENT,

    /** Prueba de transferencia: texto convencional, fuera del formato de entrenamiento (docs/08 §4). */
    TRANSFER_TEST,

    /** Medida inicial obligatoria antes de empezar a entrenar (docs/10 §83b y §84d). */
    BASELINE,
}
