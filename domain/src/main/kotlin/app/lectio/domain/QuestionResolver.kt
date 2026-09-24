package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSetCache
import app.lectio.qgen.api.QuestionSpec

/**
 * La identidad de una ventana diferida (docs/06 §7): con qué se desvía la semilla de sus ítems y
 * con qué marca se distingue **su** conjunto del de las demás.
 *
 * Las dos cosas van en el mismo tipo porque tienen que cambiar juntas: una semilla distinta sin
 * marca distinta da ítems distintos bajo el mismo identificador de conjunto —que es el defecto que
 * esto arregla, porque la persistencia devuelve entonces el conjunto viejo— y una marca distinta
 * sin semilla distinta da dos conjuntos con las mismas preguntas.
 *
 * @property salt lo que se hace `xor` con la semilla de la lectura.
 * @property versionMark lo que se añade a `generatorVersion`, que es donde `stableIdOf` mira.
 */
private data class RetentionWindow(
    val salt: Long,
    val versionMark: String,
)

/**
 * El corpus curado, visto desde el resolutor. No es un [QuestionGenerator] cualquiera: es el único
 * que sabe distinguir entre «el mejor conjunto que haya» y «una variante de calidad A nunca
 * usada», que es la distinción de la que depende toda la política de abajo.
 *
 * Lo implementa `CuratedGenerator` en `:qgen:curated`. El puerto está aquí y no allí para que
 * `:domain` no tenga que nombrar a un generador, que es lo que prohíbe docs/02 §6.
 */
interface CuratedSource {
    /** El mejor conjunto para ese segmento, sea A o B. Para entrenar. */
    suspend fun find(segment: TextSegmentRecord): GeneratedQuestionSet?

    /** Una variante de calidad A **nunca usada**. Para una medida comparable. */
    suspend fun findUnused(segment: TextSegmentRecord): GeneratedQuestionSet?
}

/**
 * **Qué preguntas se usan y cuándo** (docs/06 §1).
 *
 * La política es la regla de oro, y es la razón de que esto sea una clase y no una llamada suelta
 * desde una pantalla: **una línea base, una transferencia o un experimento jamás usan preguntas
 * generadas automáticamente**. La comparabilidad entre condiciones exige ítems de dificultad
 * conocida y estable, y mezclar calidades dentro de una comparación es la forma más rápida de
 * obtener una conclusión falsa (`CLAUDE.md`, regla 8).
 *
 * Devolver `null` es un resultado previsto y no un error: significa **«comprensión no medida»**,
 * que es lo que la app dice en vez de inventarse un número (docs/00 P1, docs/06 §3.3).
 */
class QuestionResolver(
    private val curated: CuratedSource,
    private val local: QuestionGenerator,
    private val cache: QuestionSetCache,
    private val remote: QuestionGenerator? = null,
    private val onDevice: QuestionGenerator? = null,
) {

    /**
     * @param bucket la ventana de la sonda, **obligatorio** cuando [purpose] es
     *   [Purpose.RETENTION] y sin sentido en los demás. Va con valor por defecto porque los cuatro
     *   propósitos anteriores no lo necesitan, no porque sea opcional para una sonda: sin él, dos
     *   ventanas del mismo segmento pedirían los mismos ítems, que es justo lo que docs/06 §7
     *   prohíbe al exigir variantes paralelas.
     */
    suspend fun forSegment(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
        purpose: Purpose,
        bucket: DelayBucket? = null,
    ): GeneratedQuestionSet? = when (purpose) {
        // Solo corpus curado y variante nunca usada (docs/08 §4.2). Si no queda ninguna, null:
        // la sesión no se puede hacer **como medida**, y eso es un resultado. Son los tres que
        // `Purpose.requiresCurated` marca, y se enumeran aquí para que el reparto sea exhaustivo:
        // un propósito nuevo no compila hasta que alguien decida por cuál de los tres caminos va.
        Purpose.BASELINE, Purpose.TRANSFER_TEST, Purpose.EXPERIMENT -> curated.findUnused(segment)
        Purpose.TRAINING -> forTraining(text, segment, spec)
        Purpose.RETENTION -> forRetention(text, segment, spec, bucket)
    }

    /**
     * Entrenamiento con texto propio: el mejor disponible, por orden de calidad. El corpus si el
     * segmento está en él, luego lo que ya se generó una vez para ese mismo contenido, y luego los
     * generadores en el orden de docs/06 §1. Lo que se genera se **cachea** por el hash del
     * segmento, para que el mismo trozo no dé preguntas distintas cada vez que se lee.
     *
     * De la caché **no se acepta el conjunto de una sonda**. La caché busca por el hash del
     * segmento y no sabe de propósitos, y desde que cada ventana diferida tiene conjunto propio
     * (ver [forRetention]) hay más de un conjunto generado por segmento: servir aquí el de una
     * sonda le enseñaría al lector, entrenando, las preguntas que esa sonda va a hacerle —o le
     * acaba de hacer—, y eso estropea la medida de la retención, que es lo único que la sonda mide.
     */
    private suspend fun forTraining(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
    ): GeneratedQuestionSet? {
        val known = curated.find(segment)
            ?: cache.find(segment.contentHash)?.takeUnless { RETENTION_MARK in it.generatorVersion }
        if (known != null) return known

        return firstSuccess(text, segment, spec, remote, local, onDevice)
            ?.also { cache.store(segment.contentHash, it) }
    }

    /**
     * Una sonda de retención diferida (docs/06 §7). Dos caminos, y el primero es decir que no.
     *
     * **Texto curado: `null`, o sea «sin medir».** A las ventanas diferidas les toca la variante C
     * y la variante C no existe todavía: los doce textos del MVP traen la A y la B, y la prueba
     * inmediata de la sesión ya las gasta (docs/06 §2.4 y §7). Servir la A o la B en su lugar
     * repetiría las preguntas que el lector acaba de responder —que mide memoria de la prueba, no
     * del texto— y quemaría una variante que una medida comparable necesita virgen. Se mira con
     * [CuratedSource.find] y **no** con [CuratedSource.findUnused] a propósito: lo único que se
     * quiere saber es si el segmento está en el corpus, y pedir una variante sin usar es el primer
     * paso para gastarla.
     *
     * **Texto propio: preguntas generadas** (docs/06 §7, la fila de los 7 días), con tres
     * diferencias respecto al camino de entrenamiento:
     *
     *  1. **No pasa por la caché**, ni para leer ni para escribir. Lo que la caché guarda para ese
     *     segmento es justo el conjunto de la prueba inmediata, y volver a servirlo mediría otra
     *     vez memoria de la prueba. Escribir tampoco: la caché no distingue propósitos, y la sonda
     *     le cambiaría las preguntas a la siguiente lectura del mismo trozo.
     *  2. **Pide los ítems con otra semilla, una por ventana** ([windowOf]). Un generador con
     *     semilla es determinista, así que con la misma semilla devolvería los mismos ítems, y
     *     docs/06 §7 exige variantes paralelas. Esto es lo más cerca que se puede estar de esa
     *     exigencia mientras la C no exista, y **no es una garantía**: un generador heurístico
     *     puede sacar ítems parecidos con cualquier semilla. Por eso lo generado sigue siendo
     *     calidad C y la sonda sobre texto propio es una conjetura 🟦 (docs/01), no una medida.
     *  3. **El conjunto lleva su ventana en [GeneratedQuestionSet.generatorVersion]**, y esto no
     *     es cosmético: `stableIdOf` (`QuestionPorts.kt`) deriva el identificador de
     *     `generatorId:generatorVersion:segmentHash:variant`, y **la semilla no entra**. Sin la
     *     marca, el conjunto de la sonda tendría el mismo identificador que el de la prueba
     *     inmediata del mismo segmento, `QuestionRepository.persist` devolvería el conjunto ya
     *     guardado y la sonda acabaría preguntando exactamente lo que el lector respondió al
     *     terminar de leer —lo contrario de lo que decidió docs/10 §97b—. Se marca ahí y no en
     *     [GeneratedQuestionSet.variant] porque ese campo está reservado a la `A`, la `B` y la `C`
     *     del corpus curado y es null en lo generado.
     *
     * Sin ventana (`bucket` nulo, o [DelayBucket.IMMEDIATE], que no es una sonda) devuelve `null`,
     * que es «sin medir»: un conjunto sin ventana no podría distinguirse del de la otra, y es
     * preferible no medir a medir dos veces lo mismo creyendo que son dos medidas.
     *
     * La semilla derivada es determinista: la misma sonda reabierta dos veces pregunta lo mismo,
     * que es lo que `CLAUDE.md` pide de todo lo que sortea.
     */
    private suspend fun forRetention(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
        bucket: DelayBucket?,
    ): GeneratedQuestionSet? {
        // Las dos condiciones en un solo `return` porque `ReturnCount` de detekt admite dos por
        // función y el de abajo es el que devuelve el conjunto.
        val deferred = bucket?.takeIf { it != DelayBucket.IMMEDIATE }
        if (deferred == null || curated.find(segment) != null) return null

        val window = windowOf(deferred)
        val probe = spec.copy(seed = spec.seed xor window.salt)
        return firstSuccess(text, segment, probe, remote, local, onDevice)
            ?.let { it.copy(generatorVersion = it.generatorVersion + window.versionMark) }
    }

    /**
     * La identidad de cada ventana: su sal y su marca.
     *
     * Las dos son literales y no salen de [Enum.ordinal] ni de [Enum.name] a propósito. Lo que se
     * deriva de aquí acaba **guardado**: la sal, en los ítems que la sonda preguntó; la marca,
     * dentro del identificador del conjunto. Reordenar [DelayBucket] cambiaría las semillas, y
     * renombrar uno de sus valores cambiaría los identificadores y dejaría huérfanas las sondas ya
     * respondidas. Una sonda reabierta tiene que preguntar lo que preguntó la primera vez
     * (docs/06 §7).
     *
     * [DelayBucket.IMMEDIATE] no llega aquí —lo filtra [forRetention]— pero tiene su rama porque
     * el `when` sobre un enum tiene que ser exhaustivo: si mañana se añade una ventana, esto deja
     * de compilar y alguien decide su identidad en vez de heredar una por descuido.
     */
    private fun windowOf(bucket: DelayBucket): RetentionWindow = when (bucket) {
        DelayBucket.MIN_10 -> RetentionWindow(RETENTION_SALT_MIN_10, "${RETENTION_MARK}10m")
        DelayBucket.HOURS_24 -> RetentionWindow(RETENTION_SALT_HOURS_24, "${RETENTION_MARK}24h")
        DelayBucket.DAYS_7 -> RetentionWindow(RETENTION_SALT_DAYS_7, "${RETENTION_MARK}7d")
        // La inmediata no es una sonda: la responde el lector al terminar el bloque y su conjunto
        // es el de la lectura, no una variante paralela. Sin sal y sin marca, que es lo que la
        // haría indistinguible de la lectura si alguna vez llegara hasta aquí.
        DelayBucket.IMMEDIATE -> RetentionWindow(RETENTION_SALT_UNUSED, "")
    }

    /**
     * Prueba los generadores en orden y devuelve el primero que salga. **No cachea**: eso lo
     * decide quien llama, porque una sonda de retención no debe reescribir las preguntas de la
     * lectura (ver [forRetention]).
     *
     * Con `Result` y no con `?:` por lo que dice el esbozo del documento: un `Result` fallido no
     * es `null`, así que encadenarlos con elvis se quedaría con el primer fallo. Y el orden no es
     * casual: el LLM del dispositivo va el último, por debajo del heurístico local, mientras la
     * evaluación de docs/06 §5 no demuestre que lo mejora (docs/10 §149).
     */
    private suspend fun firstSuccess(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
        vararg generators: QuestionGenerator?,
    ): GeneratedQuestionSet? {
        for (generator in generators.filterNotNull()) {
            val set = generator.generate(text, segment, spec).getOrNull() ?: continue
            return set
        }
        return null
    }

    private companion object {
        /**
         * Lo que se añade a `generatorVersion` para que el conjunto de una sonda no comparta
         * identificador con el de la lectura ni con el de la otra ventana (ver [forRetention]).
         *
         * Sirve además para reconocerlo: es la única forma que tiene [forTraining] de no servir
         * desde la caché el conjunto de una sonda. Va con `+` delante porque una versión de
         * generador no lleva ese carácter, así que la marca se ve a simple vista en la fila
         * guardada y no se confunde con un número de revisión.
         */
        const val RETENTION_MARK = "+retention-"

        /**
         * Lo que separa la semilla de cada ventana diferida de la de la prueba inmediata del mismo
         * bloque, y de la de las otras ventanas. Los valores son arbitrarios y de ellos solo
         * importan tres cosas: que ninguno sea cero, porque entonces esa sonda preguntaría lo
         * mismo que la lectura; que sean distintos entre sí, porque si no las dos ventanas
         * preguntarían lo mismo; y que **no cambien nunca**, porque una sonda reabierta tiene que
         * preguntar lo que preguntó la primera vez (docs/06 §7).
         */
        const val RETENTION_SALT_MIN_10: Long = 0x5245_5445_4E54_0A00

        /** Ver [RETENTION_SALT_MIN_10]. */
        const val RETENTION_SALT_HOURS_24: Long = 0x5245_5445_4E54_1800

        /** Ver [RETENTION_SALT_MIN_10]. */
        const val RETENTION_SALT_DAYS_7: Long = 0x5245_5445_4E54_0700

        /**
         * La rama inalcanzable de [windowOf]: [DelayBucket.IMMEDIATE] no es una sonda y nunca llega
         * ahí. Cero, que es el único valor que sería un fallo evidente si algún día llegara,
         * porque dejaría la semilla igual que la de la lectura.
         */
        const val RETENTION_SALT_UNUSED: Long = 0
    }
}
