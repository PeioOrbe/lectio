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

/**
 * Con qué se escribió un conjunto de preguntas (docs/06 §1). Decide para qué sirve: una línea base,
 * una prueba de transferencia o un experimento **solo** admiten la A (CLAUDE.md, regla 8).
 */
enum class QualityTier {
    /** Revisado por una persona contra los tres filtros de docs/06 §2.3: corpus curado o conjunto promovido. */
    A,

    /** LLM remoto con la clave del usuario (docs/06 §4). */
    B,

    /** El heurístico local, sin red (docs/06 §3). */
    C,

    /** LLM en el dispositivo (docs/06 §5). Por debajo del local mientras su evaluación no diga otra cosa. */
    D,
}

/**
 * Cuándo se **pidió** responder respecto de la lectura (docs/06 §7). La inmediata es de la fase 3; la de
 * diez minutos, de la fase 6 (el paso 10 de la sesión completa); las dos últimas necesitan la variante C
 * del corpus y `WorkManager`, y llegan en la fase 7.
 *
 * Es una etiqueta del **plan**, no una medida: el paso de retención se planifica como `MIN_10` y sus
 * respuestas se guardan con ese bucket aunque se contesten a los seis minutos —si la sesión fue rápida—
 * o a los veinte. El retraso real está en `answer.answeredAt` frente al `completedAt` de la lectura, y es
 * lo que el resumen enseña; una consulta que agrupe por este bucket agrupa lo que se pidió. No se deriva
 * de lo medido a propósito: las respuestas de un paso tienen que llevar **su** bucket para que las
 * encuentre quien las vuelva a leer (`SessionWriteRules`, `ScoreStepQuestions.stored`).
 */
enum class DelayBucket {
    /** Al terminar el bloque. */
    IMMEDIATE,

    MIN_10,
    HOURS_24,
    DAYS_7,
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

    /**
     * Texto continuo en dos columnas estrechas (docs/10 §119c, docs/07 §4.1). **Ningún plan lo programa**:
     * esa lectura se abre desde Ejercicios y es una lectura libre del modo 1, con su `REAL_TEXT`, porque las
     * dos columnas viven en la configuración congelada (`SessionConfigSnapshot.columnCount`) y de ahí las
     * leen las estadísticas y el adaptativo (`ReaderModes.readsInColumns`). El valor se conserva porque
     * `BlockKind` se guarda y es exhaustivo: el anfitrión sabe cómo nombrar un paso así y `StepRoutes`, cómo
     * abrirlo, el día que un plan lo programe —y ese día hay que revisar lo que la sesión dura (docs/07 §7.2)—.
     */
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

    /**
     * En lectura convencional, un toque con el que el lector marca «aquí he releído» (docs/10
     * §58c). Es la versión barata de una regresión: sin eye tracking no se puede saber dónde mira,
     * pero un toque deliberado sí se puede registrar, y docs/01 §2.4 dice que la regresión es el
     * dato que más importa.
     *
     * 🟦 Lo que marca es **una página, no una palabra**: `wordIndex` guarda la primera palabra de
     * la página visible, que es todo lo que se conoce. No confundir con una fijación medida.
     */
    REREAD_MARK,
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
