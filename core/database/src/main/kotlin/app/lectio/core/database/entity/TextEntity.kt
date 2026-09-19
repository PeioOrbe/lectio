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
)
