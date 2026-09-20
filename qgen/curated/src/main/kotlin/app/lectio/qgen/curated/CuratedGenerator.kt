package app.lectio.qgen.curated

import app.lectio.core.model.QualityTier
import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GenerationFailure
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSpec

/**
 * De dónde salen los conjuntos escritos a mano. Lo implementa `:data:corpus` sobre Room; aquí solo
 * está el puerto, para que la regla de oro se pueda probar sin base de datos.
 */
interface CuratedCorpus {

    /** Todos los conjuntos de ese segmento, **de más a menos calidad**. */
    suspend fun setsFor(segmentHash: String): List<GeneratedQuestionSet>

    /**
     * Los de calidad A de ese segmento **de los que nadie ha respondido nada**. Un conjunto con
     * una sola respuesta ya no sirve para una medida comparable: el lector recuerda la pregunta,
     * no el texto (docs/06 §1 y §2.5).
     */
    suspend fun unusedSetsFor(segmentHash: String): List<GeneratedQuestionSet>
}

/**
 * **Generador A — corpus curado** (docs/06 §2). No genera nada: devuelve lo que ya está escrito y
 * revisado, que es exactamente por qué es el único admisible en una medida comparable.
 *
 * Tiene dos entradas y la diferencia entre ellas es la regla de oro de docs/06 §1:
 *
 *  - [findUnused] para una línea base, una transferencia o un experimento. Calidad A y **variante
 *    nunca usada**. Si no queda ninguna, `null`, y la sesión no se puede hacer como medida: eso
 *    es un resultado, no un fallo.
 *  - [find] para entrenar, donde repetir un conjunto solo cuesta precisión, no validez.
 */
class CuratedGenerator(private val corpus: CuratedCorpus) : QuestionGenerator {

    override val id: String = ID
    override val version: String = VERSION
    override val qualityTier: QualityTier = QualityTier.A
    override val requiresNetwork: Boolean = false
    override val requiresDownload: Boolean = false

    /**
     * Solo sabe de los segmentos que están en el corpus. Es una comprobación barata y engañosa
     * —dice «sí» por el idioma, no por el texto—, así que quien decide de verdad es [find].
     */
    override fun canHandle(
        text: String,
        language: String,
    ): Boolean = language.startsWith("es")

    /**
     * El camino de `QuestionGenerator`. Lo usa la cadena de entrenamiento de docs/06 §1, que
     * prueba los generadores en orden: aquí devolver un fallo significa «este segmento no está en
     * el corpus», y el siguiente generador lo intenta.
     */
    override suspend fun generate(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
    ): Result<GeneratedQuestionSet> = find(segment)
        ?.let { Result.success(it) }
        ?: Result.failure(GenerationFailure.Unsuitable("el segmento no está en el corpus curado"))

    /** El mejor conjunto disponible para ese segmento, sea A o B. Para entrenar. */
    suspend fun find(segment: TextSegmentRecord): GeneratedQuestionSet? =
        corpus.setsFor(segment.contentHash).firstOrNull()

    /**
     * Una variante de calidad A **nunca usada**, para una medida comparable. `null` cuando se han
     * agotado: docs/06 §2.5 cuenta cuántas consume el uso real, y agotarlas es un final previsto.
     */
    suspend fun findUnused(segment: TextSegmentRecord): GeneratedQuestionSet? =
        corpus.unusedSetsFor(segment.contentHash).firstOrNull { it.qualityTier == QualityTier.A }

    companion object {
        const val ID = GeneratorIds.CURATED

        /**
         * De un conjunto del corpus se guarda `"{schemaVersion}.{revision}"` del fichero, así que
         * esta constante solo nombra al cargador. Va aparte para que un cambio en cómo se
         * interpreta el fichero se distinga de un cambio en el fichero.
         */
        const val VERSION = "CURATED_1"
    }
}
