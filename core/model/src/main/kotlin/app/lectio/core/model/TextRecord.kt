@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * Un texto de la biblioteca, tal como lo ven el dominio y las pantallas (docs/03 §2.1). Es el
 * espejo en Kotlin puro de `TextEntity`: los motores y los casos de uso no conocen Room, así que
 * `:data:library` traduce entre los dos. El contenido no va aquí: vive en un fichero y se pide
 * por [id] a `TextRepository`.
 *
 * Añadido de la fase 2: [removedAt], el borrado lógico (docs/03 §2.1). Y, de la auditoría del modelo
 * de datos (20-09-2026), la procedencia de la importación: qué decidió el usuario en la revisión, qué
 * parte del original se importó y con qué fórmulas se midió ([ImportProvenance]). Nada de eso se
 * podía reconstruir después, porque el fichero original no se copia (docs/10 §28a). De la v11, el mapa de
 * páginas ([pageMap]); de la v12 (fase 11), la serie ([series] y [seriesIndex]).
 */
@Serializable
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
     * Para qué está reservado un texto del corpus (`CorpusReservation` del fichero, docs/06 §2.2).
     * **No se entrena con él**: si se entrenara, la línea base o la prueba de transferencia se
     * quedarían sin texto virgen justo cuando hacen falta, y eso no se puede deshacer.
     *
     * `"NONE"` = se puede entrenar con él. [ImportProvenance.UNKNOWN] = no se preguntó, que es lo
     * que dicen las filas anteriores a la versión 5 de la base.
     */
    val reservedFor: String = ImportProvenance.UNKNOWN,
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
    /**
     * Uniones dudosas que el usuario confirmó a mano en la revisión (docs/10 §62b); -1 = no se
     * contaron. Las de confianza ≥ 0,7 se aplican solas, no generan decisión y **no** cuentan aquí:
     * están en [hyphenJoinsApplied], que es el número que dice cuánto tocó la cadena.
     */
    val hyphenJoinsConfirmed: Int = ImportProvenance.UNKNOWN_COUNT,
    /**
     * Uniones que el usuario rechazó, de los cortes que el limpiador resolvió en esta pasada; -1 = no
     * se contaron. Rechazar una que se habría aplicado sola también cuenta aquí.
     */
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
     * null = el documento entero o un formato sin páginas. El null es un valor legítimo de la v3, así
     * que no distingue por sí solo una fila vieja: que la fila es anterior a la v3 lo dice su
     * [pipelineVersion] en [ImportProvenance.UNKNOWN].
     */
    val sourcePages: String? = null,
    /**
     * Páginas que declara el documento original; un TXT o un MD declaran 1. null = el texto no vino
     * de un fichero (pegado o compartido). Como [sourcePages], el null es legítimo en la v3: la fila
     * anterior a la v3 la dice [pipelineVersion].
     */
    val sourcePageCount: Int? = null,
    /** Con qué fórmula se midió [extractionQuality] ([ImportProvenance]). */
    val qualityFormulaId: String = ImportProvenance.UNKNOWN,
    /** Con qué fórmula se midió [difficultyScore] ([ImportProvenance]). */
    val difficultyFormulaId: String = ImportProvenance.UNKNOWN,
    /**
     * El género que propuso la heurística (docs/10 §71b), al lado del que quedó en [genre]: sin
     * guardarlo no se puede evaluar nunca si acierta, que es lo que su propio KDoc pide comprobar.
     * null = no hubo propuesta (un texto pegado, uno curado); como [sourcePages], el null es legítimo
     * en la v3 y la fila anterior a la v3 la dice [pipelineVersion].
     */
    val genreSuggested: TextGenre? = null,
    /**
     * Uniones de palabras cortadas que quedaron aplicadas en el texto (docs/05 §3.4): las que la
     * regla 1 aplicó sola, con confianza ≥ 0,7, más las dudosas que el usuario confirmó, menos las
     * automáticas que rechazó. -1 = no se contaron (una fila anterior a la v3); 0 también cuando el
     * limpiador de guiones estaba apagado, que es lo que se sabe y lo dice [cleanersDisabled].
     *
     * Es el número que dice cuánto tocó la cadena, y no [hyphenJoinsConfirmed]: en un libro de 300
     * páginas la regla 1 une cientos de palabras sin preguntar y la revisión solo enseña las dudosas.
     * Sin esta columna, quien leyera la fila dentro de seis meses —con el original ya no disponible
     * (docs/10 §28a), que es el motivo de toda esta procedencia— concluiría que la cadena unió las
     * tres que el usuario confirmó.
     */
    val hyphenJoinsApplied: Int = ImportProvenance.UNKNOWN_COUNT,
    /**
     * Dónde empieza cada página del documento original, por índice de **palabra** global (v11, fase 9):
     * lo que el lector, la ficha y el inicio necesitan para decir «página N de M» sin cargar el cuerpo.
     * Lo escribe y lo lee `PageMap` (`:engine:ingest`); aquí es solo su forma guardada. Tres estados:
     *
     * - null = el texto no tiene páginas: pegado, TXT, MD, curado. Es un hecho y no un «no se sabe».
     * - [ImportProvenance.UNKNOWN] = un PDF importado antes de la v11: tenía páginas, pero el mapa no
     *   se calculó y el original no se guarda (docs/10 §28a), así que no se puede calcular después.
     * - `"pm1:p,w;p,w…"` = el mapa de un PDF importado desde la v11. `"pm1:"` vacío es un PDF en el que
     *   no se encontró ninguna ancla, que tampoco es lo mismo que no saberlo.
     *
     * La página es la del PDF original, no la numeración impresa, y en las zonas editadas en la revisión
     * puede errar en ±1 (conjetura 🟦, docs/01).
     */
    val pageMap: String? = null,
    /**
     * La serie a la que pertenece el libro, tal como la declara el original (v12, fase 11, G592): la de
     * los metadatos de un EPUB. **null = sin serie conocida**, y en las filas anteriores a la v12 es el
     * hecho y no un centinela: antes de la v12 nadie leía series, así que de ningún texto se sabía.
     */
    val series: String? = null,
    /**
     * El número del libro dentro de [series] (v12), con decimales porque los metadatos los admiten (un
     * «2.5» entre el 2 y el 3). null sin serie conocida o sin número declarado, con el mismo significado.
     * Un valor no finito —el infinito que da leer un `1e999`, o NaN— no llega ni a la base ni al volcado:
     * los traductores de `:data:library` lo dejan en null, porque el JSON de la copia no lo admite.
     */
    val seriesIndex: Double? = null,
)
