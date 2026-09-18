package app.lectio.core.model

/**
 * Género del texto (docs/03 §2.2). Es una variable de la medida, no una etiqueta de
 * biblioteca: el controlador adaptativo mantiene un estado por modo × género, porque leer
 * divulgación a 500 WPM no dice nada sobre leer un texto jurídico a 500 WPM (docs/04 §6).
 */
enum class TextGenre {
    NARRATIVA_SENCILLA,
    DIVULGACION,
    ENSAYO,
    ACADEMICO,
    TECNICO,
    JURIDICO,
    FILOSOFIA,
    LITERATURA,
    NOTICIAS,
    CIENTIFICO,
}
