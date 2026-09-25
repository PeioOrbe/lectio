package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSetCache
import app.lectio.qgen.api.QuestionSpec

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

    /**
     * **Todas** las variantes de calidad A nunca usadas de ese segmento, de más a menos calidad. Una
     * medida comparable son 10–12 ítems, es decir la A y la B del mismo texto **a la vez**, y en ella
     * no hay reparto que hacer (docs/06 §2.4 y §7): la línea base pregunta las dos en el mismo paso.
     *
     * Por defecto, la que devuelve [findUnused]: un origen que no sepa dar más de una sigue midiendo,
     * con menos ítems.
     */
    suspend fun findAllUnused(segment: TextSegmentRecord): List<GeneratedQuestionSet> =
        listOfNotNull(findUnused(segment))
}

/**
 * Para qué se pregunta tras una lectura, según **por qué** existe su sesión (docs/06 §1, docs/03 §2.3).
 * Es la regla de oro leída del dato que ya se guarda: una línea base, una transferencia o un experimento
 * solo admiten corpus curado sin usar, y entrenar acepta lo que haya.
 *
 * Está aquí, y no en cada pantalla, porque el `purpose` viaja por la navegación desde la lectura hasta el
 * cuestionario (`Conventional` → `Comprehension`): si cada sitio lo dedujera por su cuenta, una ruta que se
 * olvidara de pasarlo mediría una línea base con preguntas generadas sin que nada fallara.
 */
fun purposeOf(origin: SessionOrigin): Purpose = when (origin) {
    SessionOrigin.BASELINE -> Purpose.BASELINE
    SessionOrigin.TRANSFER_TEST -> Purpose.TRANSFER_TEST
    SessionOrigin.EXPERIMENT -> Purpose.EXPERIMENT
    SessionOrigin.FREE, SessionOrigin.LEVEL_PROGRAM -> Purpose.TRAINING
}

/** La sal y la marca de una ventana diferida, juntas para que no puedan divergir (ver [QuestionResolver]). */
private data class RetentionWindow(
    val salt: Long,
    val versionMark: String,
)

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
     * Todas las variantes de una **medida comparable** (docs/06 §2.4 y §7): las curadas de calidad A sin
     * usar del trozo, que se preguntan juntas y sin reparto. Vacío es «no se puede medir», como el null
     * de [forSegment].
     *
     * Solo para las medidas: entrenar no gasta dos variantes de golpe, y pedirlo aquí sería saltarse la
     * cadena de generadores de docs/06 §1 por la puerta de atrás.
     */
    suspend fun allForMeasure(
        segment: TextSegmentRecord,
        purpose: Purpose,
    ): List<GeneratedQuestionSet> {
        require(purpose.requiresCurated) { "$purpose no es una medida comparable: sus preguntas salen de forSegment" }
        return curated.findAllUnused(segment)
    }

    /**
     * Entrenamiento con texto propio: el mejor disponible, por orden de calidad. El corpus si el
     * segmento está en él, luego lo que ya se generó una vez para ese mismo contenido, y luego los
     * generadores en el orden de docs/06 §1.
     *
     * **Lo guardado del generador local tiene que dar lo que se pide** (fase 6). La caché va por el
     * hash del trozo y no mira cuántos ítems se pidieron, y el identificador de un conjunto
     * ([stableIdOf]) tampoco: un trozo generado una vez pidiendo cuatro devolvía cuatro para siempre,
     * también a los pasos de la sesión completa que piden seis para repartirlos 3 + 3
     * (docs/06 §7). Por eso un conjunto local con menos ítems que puntúan de los
     * pedidos se vuelve a generar **solo con el generador local**: es barato, no sale del dispositivo
     * y la semilla es la del trozo, así que da lo mismo cada vez. Pasar por la cadena entera le
     * enviaría el trozo al remoto cada vez que se pidiera, y el trozo se envía al remoto **una sola
     * vez en la vida** (docs/06 §4). Si volver a generarlo falla —otra versión del generador, con
     * una puerta más estricta, puede rechazar ahora el trozo—, se queda lo guardado: menos ítems de
     * los pedidos es mejor que «sin medir». Lo nuevo se guarda con el mismo identificador y sustituye
     * a lo viejo solo si nadie lo ha respondido ([QuestionRepository.persist]); uno ya respondido se
     * queda como está, y quien pidió seis recibe los que hay. Lo de los demás generadores vale tal
     * cual: el del remoto por lo mismo, y el del dispositivo tarda segundos.
     */
    private suspend fun forTraining(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
    ): GeneratedQuestionSet? {
        curated.find(segment)?.let { return it }
        // De la caché **no se acepta el conjunto de una sonda**: busca por el hash del trozo y no
        // sabe de propósitos, y desde que cada ventana diferida tiene conjunto propio hay más de uno
        // por segmento (ver [forRetention]). Servirlo aquí le enseñaría al lector, entrenando, las
        // preguntas que la sonda va a hacerle, y entonces la sonda mediría la lectura de ayer.
        val cached = cache.find(segment.contentHash)?.takeUnless { RETENTION_MARK in it.generatorVersion }
        return when {
            cached == null -> firstSuccess(text, segment, spec, remote, local, onDevice)
            cached.isLocalShortOf(spec) -> firstSuccess(text, segment, spec, local) ?: cached
            else -> cached
        }
    }

    private fun GeneratedQuestionSet.isLocalShortOf(spec: QuestionSpec): Boolean =
        generatorId == GeneratorIds.LOCAL_HEURISTIC && scoring.size < spec.count

    /**
     * Una sonda de retención diferida (docs/06 §7). Dos caminos, y el primero es decir que no.
     *
     * **Texto curado: `null`, o sea «sin medir».** A las ventanas diferidas les toca la variante C
     * y la variante C no existe todavía: los doce textos del MVP traen la A y la B, y la prueba
     * inmediata de la sesión ya las gasta (docs/06 §2.4 y §7). Se mira con [CuratedSource.find] y
     * **no** con [CuratedSource.findUnused] a propósito: lo único que se quiere saber es si el
     * segmento está en el corpus, y pedir una variante sin usar es el primer paso para gastarla.
     *
     * **Texto propio: preguntas generadas**, con tres diferencias respecto a [forTraining]:
     *
     *  1. **No pasa por la caché**, ni para leer ni para escribir: lo cacheado para ese segmento es
     *     el conjunto de la prueba inmediata, y escribir le cambiaría las preguntas a la siguiente
     *     lectura del mismo trozo. Por eso llama a [generate] y no a [firstSuccess].
     *  2. **Pide los ítems con la semilla de su ventana**, porque un generador con semilla es
     *     determinista y docs/06 §7 exige variantes paralelas. **No es una garantía**: un heurístico
     *     puede sacar ítems parecidos con cualquier semilla, así que lo generado sigue siendo
     *     calidad C y la sonda sobre texto propio es una conjetura 🟦 (docs/01).
     *  3. **El conjunto lleva su ventana en [GeneratedQuestionSet.generatorVersion]**, y esto no es
     *     cosmético: `stableIdOf` deriva el identificador de
     *     `generatorId:generatorVersion:segmentHash:variant` y **la semilla no entra**. Sin la marca,
     *     la sonda tendría el mismo identificador que la prueba inmediata del mismo segmento,
     *     `QuestionRepository.persist` devolvería el conjunto ya guardado y la sonda acabaría
     *     preguntando lo que el lector respondió al terminar de leer —lo contrario de docs/10 §97b—.
     *     Se marca ahí y no en [GeneratedQuestionSet.variant], que está reservado a la `A`, la `B` y
     *     la `C` del corpus curado.
     *
     * Sin ventana, o con [DelayBucket.IMMEDIATE], que no es una sonda, devuelve `null`: un conjunto
     * sin ventana no se distinguiría del de la otra, y es preferible no medir a medir dos veces lo
     * mismo creyendo que son dos medidas.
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
        return generate(text, segment, probe, remote, local, onDevice)
            ?.let { it.copy(generatorVersion = it.generatorVersion + window.versionMark) }
    }

    /**
     * La sal y la marca de cada ventana.
     *
     * Las dos son literales escritos a mano y no [Enum.ordinal] ni [Enum.name] a propósito: las dos
     * acaban guardadas —la sal en los ítems que la sonda preguntó, la marca dentro del identificador
     * del conjunto—, así que reordenar o renombrar un valor de [DelayBucket] dejaría huérfanas las
     * sondas ya respondidas, y una sonda reabierta tiene que preguntar lo que preguntó la primera
     * vez (docs/06 §7).
     */
    private fun windowOf(bucket: DelayBucket): RetentionWindow = when (bucket) {
        DelayBucket.MIN_10 -> RetentionWindow(RETENTION_SALT_MIN_10, "${RETENTION_MARK}10m")
        DelayBucket.HOURS_24 -> RetentionWindow(RETENTION_SALT_HOURS_24, "${RETENTION_MARK}24h")
        DelayBucket.DAYS_7 -> RetentionWindow(RETENTION_SALT_DAYS_7, "${RETENTION_MARK}7d")
        // La inmediata no es una sonda: la responde el lector al terminar el bloque y su conjunto
        // es el de la lectura, no una variante paralela. [forRetention] la filtra antes; tiene rama
        // porque el `when` sobre un enum es exhaustivo y una ventana nueva tiene que decidir su sal.
        DelayBucket.IMMEDIATE -> RetentionWindow(RETENTION_SALT_UNUSED, "")
    }

    /**
     * Prueba los generadores en orden y **cachea el primero que salga**.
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
    ): GeneratedQuestionSet? = generate(text, segment, spec, *generators)?.also {
        cache.store(segment.contentHash, it)
    }

    /**
     * Lo mismo que [firstSuccess] pero **sin tocar la caché**, que es lo que necesita [forRetention]:
     * la caché no distingue propósitos, y guardar ahí el conjunto de una sonda le cambiaría las
     * preguntas a la siguiente lectura del mismo trozo.
     */
    private suspend fun generate(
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
         * La rama que [forRetention] no deja llegar a [windowOf]: [DelayBucket.IMMEDIATE] no es una
         * sonda. Cero, que es el único valor que sería un fallo evidente si algún día llegara,
         * porque dejaría la semilla igual que la de la lectura.
         */
        const val RETENTION_SALT_UNUSED: Long = 0
    }
}
