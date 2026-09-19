package app.lectio.core.model

// Enumeraciones que se guardan por su nombre en la base de datos y en las exportaciones
// (docs/03). Renombrar una constante invalida los datos históricos: se añade al final.

/** Temporización (docs/04 §2.2): constante como condición de control, natural por defecto (docs/10 §31). */
enum class TimingModeId {
    CONSTANT,
    NATURAL,
}

/** Los seis tipos de pregunta (docs/06 §6). Sus pesos van congelados en cada sesión. */
@Suppress("MagicNumber") // los pesos por defecto de la tabla de docs/06 §6
enum class QuestionType(
    /** Peso por defecto en la comprensión ponderada. */
    val defaultWeight: Double,
) {
    LITERAL(1.0),
    MAIN_IDEA(1.5),
    INFERENCE(1.5),
    CAUSAL(1.3),
    DETAIL(0.8),
    RETENTION(1.2),
}

/** Tipo de bloque de una sesión (docs/03 §2.4). */
enum class BlockKind {
    WARMUP,
    FIXATION,
    VISUAL_FIELD,
    RSVP,
    RSVP_ORP,
    CHUNKED,
    REAL_TEXT,
    COLUMNS,
    DRILL,
    TEST,
}

/** Lo que hace el lector durante un bloque (docs/03 §2.4). Los retrocesos son el dato caro. */
enum class InteractionType {
    PAUSE,
    RESUME,
    BACK,
    FORWARD,
    SPEED_UP,
    SPEED_DOWN,
    RESTART,
}

/** De dónde sale un texto (docs/03 §2.1). */
enum class TextSource {
    PASTED,
    TXT,
    MARKDOWN,
    PDF,
    EPUB,
    CURATED,
}

/** Quién puso el género de un texto: uno puesto a mano vale más que uno adivinado (docs/05 §6). */
enum class AssignedBy {
    USER,
    HEURISTIC,
    CURATED,
}

/** Tema de la app fuera del lector (docs/03 §3): el del sistema por defecto (docs/10 §108c). */
enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    HIGH_CONTRAST,
}

/**
 * Qué es un segmento de un texto (docs/03 §2.1). Añadido en la fase 2: docs/03 no distinguía los
 * dos, y un libro tiene los dos a la vez, solapados.
 */
enum class SegmentKind {
    /** Un capítulo o sección: sale de un título (docs/05 §3.7, docs/10 §65b). Sirve para elegir qué leer. */
    CHAPTER,

    /**
     * Un trozo de entrenamiento (docs/05 §5, docs/10 §68d y §69b): lo que se lee en una sesión. Nunca
     * cruza el límite de un capítulo.
     */
    CHUNK,
}
