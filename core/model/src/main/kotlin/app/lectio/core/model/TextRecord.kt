package app.lectio.core.model

import java.time.Instant

/**
 * Un texto de la biblioteca, tal como lo ven el dominio y las pantallas (docs/03 §2.1). Es el
 * espejo en Kotlin puro de `TextEntity`: los motores y los casos de uso no conocen Room, así que
 * `:data:library` traduce entre los dos. El contenido no va aquí: vive en un fichero y se pide
 * por [id] a `TextRepository`.
 *
 * Añadido de la fase 2: [removedAt], el borrado lógico (docs/03 §2.1).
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
)
