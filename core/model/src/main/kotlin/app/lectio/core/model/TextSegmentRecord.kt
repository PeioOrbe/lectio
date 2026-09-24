package app.lectio.core.model

import kotlinx.serialization.Serializable

/**
 * Un segmento de un texto (docs/03 §2.1), espejo en Kotlin puro de `TextSegmentEntity`. Los
 * offsets apuntan al fichero del texto limpio: `[charStart, charEnd)`.
 *
 * Una sesión se hace sobre un trozo ([SegmentKind.CHUNK]) y guarda su id en `segmentId`: el trozo
 * es la unidad comparable entre sesiones (docs/05 §5). Los capítulos ([SegmentKind.CHAPTER]) solo
 * sirven para elegir por dónde leer, y sus trozos caen siempre dentro de ellos.
 */
@Serializable
data class TextSegmentRecord(
    val id: String,
    val textId: String,
    val kind: SegmentKind,
    /** El título del capítulo, o el del capítulo del trozo; vacío si el texto no tiene títulos. */
    val label: String,
    /** Orden entre los segmentos de su mismo [kind], desde 0. */
    val orderIndex: Int,
    val charStart: Int,
    val charEnd: Int,
    /** SHA-256 del texto del segmento: caché de preguntas (docs/06 §1). */
    val contentHash: String,
    val wordCount: Int,
    val syllableCount: Int,
    /** Recalculada por segmento: un libro no es homogéneo. */
    val difficultyScore: Double,
    /** Un libro puede cambiar de registro entre capítulos; null = el del texto. */
    val genreOverride: TextGenre?,
    val hasQuestionSet: Boolean,
    /**
     * Letras y cifras del segmento, la misma unidad que `TextMetrics.charCount` y que
     * `TextRecord.charCount`: el trozo es la unidad comparable entre sesiones y le faltaba el
     * denominador de los caracteres por minuto de docs/04 §7.3, que el texto sí tenía. -1 =
     * no se sabe, en las filas anteriores a la versión 3 de la base ([ImportProvenance.UNKNOWN_COUNT]).
     */
    val charCount: Int = ImportProvenance.UNKNOWN_COUNT,
)
