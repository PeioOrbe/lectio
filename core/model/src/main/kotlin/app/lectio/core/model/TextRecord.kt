package app.lectio.core.model

import java.time.Instant

/**
 * Un texto de la biblioteca, tal como lo ven el dominio y las pantallas (docs/03 §2.1). Es el
 * espejo en Kotlin puro de `TextEntity`: los motores y los casos de uso no conocen Room, así que
 * `:data:library` traduce entre los dos. El contenido no va aquí: vive en un fichero y se pide
 * por [id] a `TextRepository`.
 *
 * Añadido de la fase 2: [removedAt], el borrado lógico (docs/03 §2.1). Y, de la auditoría del modelo
 * de datos (20-09-2026), la procedencia de la importación: qué decidió el usuario en la revisión, qué
 * parte del original se importó y con qué fórmulas se midió ([ImportProvenance]). Nada de eso se
 * podía reconstruir después, porque el fichero original no se copia (docs/10 §28a).
 */
data class TextRecord(
    val id: String,
    val title: String,
    val author: String?,
    val source: TextSource,
    val originalUri: String?,
    /** Ruta relativa a `filesDir` del texto ya limpio. */
    val contentPath: String,
    /** SHA-256 del texto limpio, en hexadecimal. */
    val contentHash: String,
    val language: String,
    val genre: TextGenre,
    val genreAssignedBy: AssignedBy,
    val wordCount: Int,
    val charCount: Int,
    val syllableCount: Int,
    val sentenceCount: Int,
    val paragraphCount: Int,
    val inflesz: Double?,
    val fernandezHuerta: Double?,
    val meanWordLength: Double,
    val meanSentenceLength: Double,
    /** null sin lista de frecuencias (P7): no se sabe, que no es lo mismo que 0. */
    val rareWordRatio: Double?,
    /** Con qué lista se midió; `"NONE"` sin lista. */
    val lexiconId: String,
    val difficultyScore: Double,
    val ocrUsed: Boolean,
    val extractionQuality: Double,
    val importedAt: Instant,
    val lastOpenedAt: Instant?,
    val isCurated: Boolean,
    /**
     * Cuándo salió de la biblioteca; null mientras está en ella (docs/03 §2.1). Un texto con
     * sesiones no se borra: se quita de la biblioteca y la fila se queda, porque `session.textId`
     * no es clave ajena y el histórico tiene que poder decir qué se leyó. La búsqueda por hash lo
     * sigue viendo, para que reimportarlo no cree un duplicado; pero encontrarlo no lo devuelve a
     * la biblioteca: quien importa, si lo que encuentra tiene [removedAt], tiene que devolverlo
     * (`TextDao.restore`).
     */
    val removedAt: Instant? = null,
    /**
     * Los limpiadores apagados en la revisión, por su id de `CleanerIds` y separados por coma; vacío
     * = ninguno apagado, [ImportProvenance.UNKNOWN] en las filas anteriores a la versión 3 de la base.
     */
    val cleanersDisabled: String = ImportProvenance.UNKNOWN,
    /** Uniones de palabras cortadas que quedaron aplicadas (docs/05 §3.4); -1 = no se contaron. */
    val hyphenJoinsConfirmed: Int = ImportProvenance.UNKNOWN_COUNT,
    /** Uniones que el usuario rechazó, de las que el limpiador propuso; -1 = no se contaron. */
    val hyphenJoinsRejected: Int = ImportProvenance.UNKNOWN_COUNT,
    /**
     * Si el texto pasó por el editor de texto plano de la revisión (docs/05 §4). Un booleano no tiene
     * centinela: en las filas anteriores a la versión 3 queda false, y que no se sepa se ve en
     * [pipelineVersion], que en ellas es [ImportProvenance.UNKNOWN].
     */
    val manuallyEdited: Boolean = false,
    /** Con qué versión de la cadena de limpiadores se produjo ([ImportProvenance]). */
    val pipelineVersion: String = ImportProvenance.UNKNOWN,
    /**
     * Las páginas elegidas al importar, en la forma canónica de `PageRanges.format` («12–18, 25»);
     * null = el documento entero, o un formato sin páginas, o una fila anterior a la versión 3.
     */
    val sourcePages: String? = null,
    /** Páginas del documento original; null en un formato sin páginas o en una fila anterior a la v3. */
    val sourcePageCount: Int? = null,
    /** Con qué fórmula se midió [extractionQuality] ([ImportProvenance]). */
    val qualityFormulaId: String = ImportProvenance.UNKNOWN,
    /** Con qué fórmula se midió [difficultyScore] ([ImportProvenance]). */
    val difficultyFormulaId: String = ImportProvenance.UNKNOWN,
    /**
     * El género que propuso la heurística (docs/10 §71b), al lado del que quedó en [genre]: sin
     * guardarlo no se puede evaluar nunca si acierta, que es lo que su propio KDoc pide comprobar.
     * null si no se propuso ninguno (un texto pegado, uno curado) o en una fila anterior a la v3.
     */
    val genreSuggested: TextGenre? = null,
)
