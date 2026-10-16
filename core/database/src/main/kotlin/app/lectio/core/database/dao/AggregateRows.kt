package app.lectio.core.database.dao

import java.time.Instant

/*
 * Filas de las consultas agregadas de la biblioteca (docs/05 §6): no son tablas, son lo que
 * devuelve un GROUP BY. Room las rellena por el nombre de columna, y por eso cada alias del SQL
 * coincide con el de su campo.
 */

/** Cuántos segmentos de un tipo tiene un texto ([TextDao.observeSegmentCounts]). */
data class SegmentCountRow(
    val textId: String,
    val count: Int,
)

/** Lo que la biblioteca sabe de las sesiones de un texto ([SessionDao.observeReadingSummaries]). */
data class TextReadingRow(
    val textId: String,
    /** Cuándo empezó su última sesión, acabada o no. */
    val lastReadAt: Instant,
    /**
     * Trozos distintos leídos: `segmentId` de sus pasos completados o de las continuaciones que
     * llegaron al final (v11, `continuedToEnd`).
     */
    val completedSegments: Int,
    /**
     * Si alguna sesión completada leyó el texto entero sin trozo (`segmentId` nulo): así se leían en
     * la fase 1. Esas sesiones no cuentan en [completedSegments] y sin esto el texto saldría en la
     * biblioteca como «0 de N trozos» y sin terminar, que no es verdad.
     */
    val readWholeBeforeChunks: Boolean,
)
