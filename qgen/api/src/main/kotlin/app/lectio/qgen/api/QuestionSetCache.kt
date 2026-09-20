package app.lectio.qgen.api

/**
 * La caché de conjuntos por hash del segmento (docs/06 §1 y §4).
 *
 * Se guarda por `TextSegment.contentHash` y no por el identificador del segmento: si el usuario
 * vuelve a importar el mismo PDF, el segmento es otra fila pero el texto es el mismo, y volver a
 * generar daría preguntas distintas para el mismo contenido. Con el hash del **texto entero** en
 * cambio devolvería las preguntas de otro capítulo del mismo libro.
 *
 * Para el generador remoto es además lo que hace que un segmento se envíe **una sola vez en la
 * vida** del documento, que es una promesa de privacidad y no solo un ahorro.
 *
 * La implementación vive en `:data:sessions` (Room): aquí solo está el puerto, para que los
 * generadores se puedan probar en la JVM sin base de datos.
 */
interface QuestionSetCache {

    suspend fun find(segmentHash: String): GeneratedQuestionSet?

    suspend fun store(
        segmentHash: String,
        set: GeneratedQuestionSet,
    )
}

/** La caché que no guarda nada, para los tests y para la primera pantalla que no la necesite. */
object NoQuestionSetCache : QuestionSetCache {
    override suspend fun find(segmentHash: String): GeneratedQuestionSet? = null

    override suspend fun store(
        segmentHash: String,
        set: GeneratedQuestionSet,
    ) = Unit
}
