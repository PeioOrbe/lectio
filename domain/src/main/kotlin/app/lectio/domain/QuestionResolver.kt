package app.lectio.domain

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

    suspend fun forSegment(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
        purpose: Purpose,
    ): GeneratedQuestionSet? = if (purpose.requiresCurated) {
        // Solo corpus curado y variante nunca usada (docs/08 §4.2). Si no queda ninguna, null:
        // la sesión no se puede hacer **como medida**, y eso es un resultado.
        curated.findUnused(segment)
    } else {
        forTraining(text, segment, spec)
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
     * (docs/fase-6-diseno.md §3.4). Por eso un conjunto local con menos ítems que puntúan de los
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
        val cached = cache.find(segment.contentHash)
        return when {
            cached == null -> firstSuccess(text, segment, spec, remote, local, onDevice)
            cached.isLocalShortOf(spec) -> firstSuccess(text, segment, spec, local) ?: cached
            else -> cached
        }
    }

    private fun GeneratedQuestionSet.isLocalShortOf(spec: QuestionSpec): Boolean =
        generatorId == GeneratorIds.LOCAL_HEURISTIC && scoring.size < spec.count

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
    ): GeneratedQuestionSet? {
        for (generator in generators.filterNotNull()) {
            val set = generator.generate(text, segment, spec).getOrNull() ?: continue
            cache.store(segment.contentHash, set)
            return set
        }
        return null
    }
}
