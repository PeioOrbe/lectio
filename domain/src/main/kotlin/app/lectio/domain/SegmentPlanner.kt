package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.tokenizer.Lexicon
import app.lectio.engine.tokenizer.Token

/**
 * Un segmento tal como quedaría al guardar el texto: todo lo de [TextSegmentRecord] menos los
 * identificadores, que se ponen al guardar.
 */
data class PlannedSegment(
    val kind: SegmentKind,
    /** El título del capítulo (o del capítulo del trozo); vacío si el texto no tiene títulos. */
    val label: String,
    val orderIndex: Int,
    val charStart: Int,
    val charEnd: Int,
    val wordCount: Int,
    val syllableCount: Int,
    val difficultyScore: Double,
    /** SHA-256 de `body.substring(charStart, charEnd).trim()`: la caché de preguntas (docs/06 §1). */
    val contentHash: String,
)

/** Capítulos y trozos de un texto (docs/03 §2.1, docs/05 §5). */
data class SegmentPlan(
    /** Vacío si el texto no tiene títulos: entonces los trozos cubren el texto entero. */
    val chapters: List<PlannedSegment>,
    /** Cubren el cuerpo sin huecos y nunca cruzan un capítulo. */
    val chunks: List<PlannedSegment>,
) {
    fun toRecords(
        textId: String,
        ids: IdSource,
    ): List<TextSegmentRecord> = (chapters + chunks).map {
        TextSegmentRecord(
            id = ids.newId(),
            textId = textId,
            kind = it.kind,
            label = it.label,
            orderIndex = it.orderIndex,
            charStart = it.charStart,
            charEnd = it.charEnd,
            contentHash = it.contentHash,
            wordCount = it.wordCount,
            syllableCount = it.syllableCount,
            difficultyScore = it.difficultyScore,
            genreOverride = null,
            hasQuestionSet = false,
        )
    }
}

/**
 * Parte un texto compuesto en capítulos y trozos de entrenamiento.
 *
 * - **Capítulos**: cada título del nivel más alto que aparece en el texto abre uno, hasta el
 *   siguiente de ese nivel o el final; los de nivel inferior no cortan capítulos. Lo que haya antes
 *   del primer título es un capítulo sin etiqueta. Títulos seguidos del mismo nivel sin cuerpo entre
 *   ellos («Parte I» y «Capítulo 1») dan un solo capítulo con las etiquetas unidas por « · ». Un
 *   capítulo sin palabras no se guarda.
 * - **Trozos**: [app.lectio.engine.ingest.TrainingChunker] sobre cada capítulo, con la configuración de
 *   los ajustes (docs/10 §68d); la etiqueta de cada trozo es la de su capítulo.
 * - **Medidas** de cada segmento: palabras y sílabas de sus tokens, y la dificultad con
 *   `TextMetrics.of` sobre esos tokens y el léxico en uso ("un libro no es homogéneo", docs/03 §2.1).
 */
object SegmentPlanner {
    fun plan(
        composed: ComposedText,
        tokens: List<Token>,
        lexicon: Lexicon,
        chunkConfig: ChunkConfig,
    ): SegmentPlan = TODO("oleada 2")
}
