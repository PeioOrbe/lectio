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
 *
 * Versión 12 (fase 11): la serie de un EPUB, [series] y [seriesIndex]. Las marcas y los subrayados
 * cuelgan del texto en sus propias tablas ([BookmarkEntity], [HighlightEntity]), y los estilos van con
 * el cuerpo en `filesDir`, no aquí (G591).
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
     * `"BASELINE"`, `"TRANSFER"`, `"NONE"`, o `"UNKNOWN"` en las filas anteriores a la v5. Con él,
     * el entrenamiento no gasta los textos que la línea base necesita vírgenes (docs/06 §2.2).
     */
    val reservedFor: String,
    /**
     * Cuándo salió de la biblioteca; null = está en ella (docs/03 §2.1). Un texto con sesiones no se
     * borra: `session.textId` no es clave ajena, y borrar la fila dejaría sesiones que apuntan a un
     * texto que ya no existe. Se marca aquí y la fila se queda; uno sin sesiones se borra entero.
     */
    val removedAt: Instant?,

    // --- procedencia de la importación (v3); centinelas para las filas de la v2 (docs/03 §4) ---
    /** Ids de `CleanerIds` separados por coma; `""` = ninguno apagado, `"UNKNOWN"` en la v2. */
    val cleanersDisabled: String,
    /**
     * Uniones de palabras cortadas que quedaron aplicadas en el texto (docs/05 §3.4), las de la
     * regla 1 y las que el usuario confirmó; -1 en la v2. Es el número que dice cuánto tocó la
     * cadena: en un libro de 300 páginas suele ser de cientos, y [hyphenJoinsConfirmed] de unos
     * pocos. Con el limpiador de guiones apagado es 0, que es lo que se sabe, y lo dice
     * [cleanersDisabled].
     */
    val hyphenJoinsApplied: Int,
    /**
     * Uniones dudosas que el usuario confirmó a mano en la revisión (docs/10 §62b); -1 en la v2. Las
     * de confianza ≥ 0,7 se aplican solas, no generan decisión y **no** cuentan aquí: están en
     * [hyphenJoinsApplied].
     */
    val hyphenJoinsConfirmed: Int,
    /** Uniones que el usuario rechazó, de los cortes que el limpiador resolvió; -1 en la v2. */
    val hyphenJoinsRejected: Int,
    /** Pasó por el editor de texto plano (docs/05 §4). En la v2 queda false: lo dice [pipelineVersion]. */
    val manuallyEdited: Boolean,
    /** Versión de la cadena de limpiadores; `"UNKNOWN"` en la v2. */
    val pipelineVersion: String,
    /**
     * Las páginas elegidas, en la forma de `PageRanges.format`; null = el documento entero o un
     * formato sin páginas. El null es también un valor legítimo de la v3, así que no distingue una
     * fila vieja por sí solo: que la fila es de la v2 lo dice su [pipelineVersion] en `"UNKNOWN"`.
     */
    val sourcePages: String?,
    /**
     * Páginas que declara el original; un TXT o un MD declaran 1. null = el texto no vino de un
     * fichero (pegado o compartido). Como [sourcePages], el null es legítimo en la v3: la fila vieja
     * la dice [pipelineVersion].
     */
    val sourcePageCount: Int?,
    /** Con qué fórmula se midió [extractionQuality]; `"UNKNOWN"` en la v2. */
    val qualityFormulaId: String,
    /** Con qué fórmula se midió [difficultyScore]; `"UNKNOWN"` en la v2. */
    val difficultyFormulaId: String,
    /**
     * Lo que propuso la heurística de género (docs/10 §71b); null = no hubo propuesta (un texto
     * pegado, uno curado). Como [sourcePages], el null es legítimo en la v3: la fila vieja la dice
     * [pipelineVersion].
     */
    val genreSuggested: TextGenre?,

    // --- páginas (v11, fase 9) ---
    /**
     * El mapa de páginas de un PDF (`PageMap.encode`, «pm1:página,palabra;…»), por índice de palabra
     * global; los tres estados, en `TextRecord.pageMap`. null = sin páginas (pegado, TXT, MD, curado),
     * que es un hecho; `"UNKNOWN"` = un PDF anterior a la v11, que tenía páginas y no se le calcularon.
     * La migración 10 → 11 escribe el centinela **solo en los PDF**: marcar también los pegados diría
     * que tuvieron páginas y no se sabe cuáles. Sin `defaultValue`, como las columnas de la v3.
     */
    val pageMap: String? = null,

    // --- serie (v12, fase 11) ---
    /**
     * La serie del libro tal como la declara su EPUB; null = sin serie conocida (G592). En las filas
     * anteriores a la v12 el nulo es **el hecho** y no un centinela que esconda un valor: hasta la v12
     * ninguna importación leía series, así que de ningún texto se conocía. Sin `defaultValue`, como
     * [pageMap].
     */
    val series: String? = null,
    /** El número dentro de [series] (1, 2, 2,5…); null sin serie o si el libro no lo dice. */
    val seriesIndex: Double? = null,
)
