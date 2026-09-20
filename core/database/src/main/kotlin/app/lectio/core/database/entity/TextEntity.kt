package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import java.time.Instant

/**
 * Un texto de la biblioteca (docs/03 §2.1). El contenido va a `filesDir/texts/{id}.txt`, no a
 * la base de datos: un capítulo de 60.000 palabras son ~350 KB, y meterlo aquí haría que cada
 * consulta arrastrara BLOBs y que las migraciones fueran lentas. Aquí solo metadatos.
 *
 * Versión 2 (fase 2): [removedAt], el borrado lógico. Sus segmentos, capítulos y trozos, están en
 * [TextSegmentEntity].
 *
 * Versión 3 (auditoría del modelo de datos, 20-09-2026): la procedencia de la importación. Lo que
 * decide cómo quedó un texto —los limpiadores apagados, las uniones confirmadas y rechazadas, el
 * editor, las páginas elegidas— no se guardaba, y es irrecuperable porque el fichero original no se
 * copia (docs/10 §28a). Con las dos fórmulas que lo miden va su identificador, como con `lexiconId`:
 * las dos son conjeturas que van a recalibrarse ([app.lectio.core.model.ImportProvenance]).
 */
@Entity(
    tableName = "text",
    indices = [Index("contentHash", unique = true), Index("genre"), Index("difficultyScore")],
)
data class TextEntity(
    /** UUID. */
    @PrimaryKey val id: String,
    val title: String,
    val author: String?,
    val source: TextSource,
    /** Solo referencia; el archivo no se copia salvo petición (docs/10 §28a). */
    val originalUri: String?,
    /** Ruta relativa a `filesDir` del texto ya limpio. */
    val contentPath: String,
    /** SHA-256 del texto limpio: deduplicación y caché de preguntas. */
    val contentHash: String,
    /** "es", "en". */
    val language: String,
    val genre: TextGenre,
    val genreAssignedBy: AssignedBy,
    val wordCount: Int,
    val charCount: Int,
    val syllableCount: Int,
    val sentenceCount: Int,
    val paragraphCount: Int,
    /** Índice de Szigriszt-Pazos. */
    val inflesz: Double?,
    val fernandezHuerta: Double?,
    val meanWordLength: Double,
    val meanSentenceLength: Double,
    /** Proporción fuera de las 5.000 más frecuentes; null mientras no haya léxico (P7). */
    val rareWordRatio: Double?,
    /** Con qué lista de frecuencias se midió; `"NONE"` sin lista. */
    val lexiconId: String,
    /** 0..1 compuesto (docs/04 §5.3). */
    val difficultyScore: Double,
    /** Texto obtenido por OCR: calidad reducida (docs/05 §2.1). */
    val ocrUsed: Boolean,
    /** 0..1 (docs/05 §7); 1 en un texto pegado, que no se extrae de ningún formato. */
    val extractionQuality: Double,
    val importedAt: Instant,
    val lastOpenedAt: Instant?,
    /** Texto del corpus incluido: no se borra. */
    val isCurated: Boolean,
    /**
     * Cuándo salió de la biblioteca; null = está en ella (docs/03 §2.1). Un texto con sesiones no se
     * borra: `session.textId` no es clave ajena, y borrar la fila dejaría sesiones que apuntan a un
     * texto que ya no existe. Se marca aquí y la fila se queda; uno sin sesiones se borra entero.
     */
    val removedAt: Instant?,

    // --- procedencia de la importación (v3); centinelas para las filas de la v2 (docs/03 §4) ---
    /** Ids de `CleanerIds` separados por coma; `""` = ninguno apagado, `"UNKNOWN"` en la v2. */
    val cleanersDisabled: String,
    /** Uniones de palabras cortadas aplicadas (docs/05 §3.4); -1 en la v2. */
    val hyphenJoinsConfirmed: Int,
    /** Uniones propuestas que el usuario rechazó; -1 en la v2. */
    val hyphenJoinsRejected: Int,
    /** Pasó por el editor de texto plano (docs/05 §4). En la v2 queda false: lo dice [pipelineVersion]. */
    val manuallyEdited: Boolean,
    /** Versión de la cadena de limpiadores; `"UNKNOWN"` en la v2. */
    val pipelineVersion: String,
    /** Las páginas elegidas, en la forma de `PageRanges.format`; null = todo, sin páginas, o la v2. */
    val sourcePages: String?,
    /** Páginas del original; null sin páginas o en la v2. */
    val sourcePageCount: Int?,
    /** Con qué fórmula se midió [extractionQuality]; `"UNKNOWN"` en la v2. */
    val qualityFormulaId: String,
    /** Con qué fórmula se midió [difficultyScore]; `"UNKNOWN"` en la v2. */
    val difficultyFormulaId: String,
    /** Lo que propuso la heurística de género (docs/10 §71b); null sin propuesta y en la v2. */
    val genreSuggested: TextGenre?,
)
