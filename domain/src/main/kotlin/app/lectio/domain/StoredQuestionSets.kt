package app.lectio.domain

import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.BookQuestionMarks
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.QuestionSetCache

/**
 * El camino de vuelta: de lo guardado a lo que entienden los puertos de `:qgen:api`.
 *
 * Se pierde el identificador de cada ítem, y no importa: lo que se devuelve así vuelve a pasar por
 * [QuestionRepository.persist], que es idempotente y recupera las mismas filas.
 */
fun StoredQuestionSet.asGenerated(): GeneratedQuestionSet = GeneratedQuestionSet(
    segmentHash = set.segmentHash,
    generatorId = set.generatorId,
    generatorVersion = set.generatorVersion,
    qualityTier = set.qualityTier,
    language = set.language,
    variant = set.variant,
    questions = questions.sortedBy { it.orderIndex }.map { question ->
        GeneratedQuestion(
            type = question.type,
            stem = question.stem,
            options = question.options,
            correctIndex = question.correctIndex,
            sourceCharStart = question.sourceCharStart,
            sourceCharEnd = question.sourceCharEnd,
            isTrap = question.isTrap,
        )
    },
)

/**
 * El corpus curado leído de la base. Filtra por [GeneratorIds.CURATED] y no se fía de la etiqueta
 * de calidad: un conjunto generado con etiqueta A no debería existir, pero si existiera, esto
 * impide que entre en una línea base por la puerta de atrás.
 */
class StoredCuratedSource(private val questions: QuestionRepository) : CuratedSource {

    override suspend fun find(segment: TextSegmentRecord) = questions
        .setsFor(segment.contentHash)
        .firstOrNull { it.set.generatorId == GeneratorIds.CURATED }
        ?.asGenerated()

    override suspend fun findUnused(segment: TextSegmentRecord) = findAllUnused(segment).firstOrNull()

    /** Las dos variantes que gasta una medida comparable (docs/06 §2.4), en el orden del repositorio. */
    override suspend fun findAllUnused(segment: TextSegmentRecord) = questions
        .unusedSetsFor(segment.contentHash)
        .filter { it.set.generatorId == GeneratorIds.CURATED }
        .map { it.asGenerated() }
}

/**
 * La marca que lleva en su `generatorVersion` el conjunto de una sonda de retención diferida
 * (`QuestionResolver.forRetention`, docs/06 §7): `LOCAL_1+retention-24h`.
 *
 * Se añade a `generatorVersion` para que el conjunto de una sonda no comparta identificador con el de la
 * lectura ni con el de la otra ventana, y sirve además para reconocerlo: es la única forma de no servir
 * desde la caché el conjunto de una sonda. Va con `+` delante porque una versión de generador no lleva
 * ese carácter, así que se ve a simple vista en la fila guardada. Hay **una sola copia**: la escribe el
 * resolutor y la lee esta caché, y `BookQuestionCacheTest` guarda una sonda escrita por el resolutor y
 * comprueba que la caché no la sirve. Acaba guardada dentro del identificador de cada conjunto de sonda,
 * así que no cambia.
 */
internal const val RETENTION_MARK = "+retention-"

/**
 * La caché de conjuntos generados (docs/06 §1 y §4). Solo devuelve lo **generado para la lectura de ese
 * trozo**, y deja fuera tres clases de conjunto que comparten su hash:
 *
 *  - **Lo curado**: ya lo busca antes [QuestionResolver], y devolverlo por aquí escondería de dónde salió.
 *  - **Lo del libro** ([BookQuestionMarks]): las preguntas que escribe el modelo del PC para el
 *    cuestionario del libro son calidad B y le ganarían por calidad al C del heurístico local, así que
 *    el resolutor las serviría como preguntas **inmediatas**: moverían el adaptativo y se gastarían
 *    antes del cuestionario del libro, que es justo lo que docs/10 §145 descarta («no entra en el
 *    QuestionResolver»). Se reconocen por la marca y no solo por el generador, para no cerrar la puerta a
 *    un generador remoto futuro dentro del resolutor.
 *  - **Lo de una sonda** ([RETENTION_MARK]): son las preguntas que la sonda de 24 h o de 7 días va a
 *    hacer, y servirlas al entrenar haría que la sonda midiera la lectura de ayer.
 *
 * Los tres se descartan **antes** de quedarse con el primero, y eso es lo que importa. Filtrar después
 * —como hacía el resolutor con las sondas— deja que un conjunto que no vale esconda uno que sí: una sonda
 * se guarda más tarde que la prueba inmediata del mismo trozo y, a igual calidad, sale antes, así que la
 * caché devolvía la sonda, el resolutor la tiraba y el conjunto de la lectura se volvía a generar como si
 * no existiera.
 */
class StoredQuestionSetCache(private val questions: QuestionRepository) : QuestionSetCache {

    override suspend fun find(segmentHash: String): GeneratedQuestionSet? = questions
        .setsFor(segmentHash)
        .firstOrNull { it.isForReading() }
        ?.asGenerated()

    private fun StoredQuestionSet.isForReading(): Boolean = set.generatorId != GeneratorIds.CURATED &&
        !BookQuestionMarks.isBookSet(set.generatorId, set.generatorVersion) &&
        RETENTION_MARK !in set.generatorVersion

    override suspend fun store(
        segmentHash: String,
        set: GeneratedQuestionSet,
    ) {
        questions.persist(set, segmentId = null)
    }
}
