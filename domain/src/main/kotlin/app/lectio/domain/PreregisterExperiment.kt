package app.lectio.domain

import app.lectio.core.model.ExperimentAvailability
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.ExperimentTemplate
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.coherent
import app.lectio.core.model.coherentWith
import app.lectio.engine.rsvp.ChunkTiming
import app.lectio.engine.rsvp.baseMillis
import java.time.Clock
import kotlinx.coroutines.flow.first

/*
 * El preregistro (docs/08 §2 y §3.1, docs/10 §129a): la hipótesis, la predicción y el reparto entero se
 * escriben **antes** de la primera sesión y quedan bloqueados. No hay borrador: la fila nace en «Empezar»
 * y ninguna consulta del DAO puede reescribir la hipótesis ni la predicción, así que lo que este caso de
 * uso decide no se puede deshacer después.
 */

/**
 * Lo que el lector rellena en el formulario de docs/08 §2: el nombre que le da, la hipótesis en sus
 * palabras, la predicción que va a comprobar, cuántas sesiones por condición, el género de **todos** sus
 * textos y lo que define la condición ([targetWpm], [chunkWordsPerFixation]).
 *
 * No trae ni diseño ni brazos: los da [ExperimentCatalog] a partir de [templateId], y eso es lo que impide
 * preregistrar un experimento que no sea uno de los cinco de docs/08 §3.
 */
data class NewExperiment(
    val templateId: ExperimentId,
    /** El nombre del lector («¿Me sirve el ORP?»), no el del catálogo. Se guarda tal cual. */
    val name: String,
    /**
     * En prosa y en las palabras del lector, que es lo único que no se puede estructurar: es cualitativa
     * y no la comprueba nadie. En blanco no es un preregistro ([PreregisterResult.EmptyHypothesis]).
     */
    val hypothesis: String,
    /**
     * La sugerida del catálogo o la que escriba el lector; se comprueba contra los brazos antes de
     * escribirla ([PredictedOutcome.coherentWith]), porque una predicción que no se puede comprobar
     * quedaría bloqueada para siempre con el veredicto «no se puede decir».
     */
    val prediction: PredictedOutcome,
    val genre: TextGenre,
    /**
     * El WPM objetivo de los brazos con marcapasos, que **se congela en la fila** (decidido al abrir la
     * fase 8): es lo que define la condición, y moverlo a mitad compararía dos cosas distintas.
     */
    val targetWpm: Int,
    /** Las palabras por fijación del brazo que agrupa; null cuando ninguno agrupa. */
    val chunkWordsPerFixation: Int? = null,
    /** 12 por condición (docs/10 §130b). El contrapeso ABBA pide un número par. */
    val sessionsPerArm: Int = ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM,
)

/**
 * Cómo salió el preregistro: escrito, con su fila y sus plazas, o una negativa con lo que hace falta para
 * arreglarla. **Ninguna negativa escribe nada**, y por eso todas dicen las dos cifras o el dato que le
 * falta a la pantalla para explicarse sin volver a preguntar.
 */
sealed interface PreregisterResult {
    /**
     * Escrito: la fila y **todas** sus plazas, en una transacción. Desde este momento los trozos de las
     * plazas sin cumplir están reservados y ninguna sesión de entrenamiento los puede gastar.
     */
    data class Preregistered(
        val run: ExperimentRunRecord,
        val slots: List<ExperimentSlotRecord>,
    ) : PreregisterResult

    /** Las negativas, juntas para que la pantalla pueda tratarlas como una sola cosa. */
    sealed interface Rejected : PreregisterResult

    /**
     * Ese experimento no se puede ejecutar hoy, y [availability] dice por qué: A es la línea base y se
     * mide con el plan de docs/07 §6.2, C se retiró de la v1 por falta de datos y E espera a que el corpus
     * dé de sí (docs/10 §176d). No es una propiedad del experimento sino del proyecto, así que la
     * negativa la cita y no la interpreta.
     */
    data class NotRunnable(
        val id: ExperimentId,
        val availability: ExperimentAvailability,
    ) : Rejected

    /**
     * Ya hay uno en curso: como mucho hay uno (docs/03 §2.9), porque dos a la vez intercalarían
     * condiciones y arruinarían los dos.
     *
     * [run] es el que está abierto, o **null** si se cerró entre que la transacción lo vio y esta negativa
     * lo fue a buscar. La negativa sigue siendo verdad —esta llamada no escribió nada— y volver a
     * intentarlo ya puede funcionar; decir «hay otro» sin poder decir cuál es peor que no decirlo, pero
     * inventarse una fila sería mucho peor.
     */
    data class AnotherInProgress(val run: ExperimentRunRecord?) : Rejected

    /**
     * No hay trozos curados de calidad A nunca leídos para llenar las plazas: pide [needed] y hay
     * [available] del género [genre] (docs/06 §2.5).
     *
     * **Es el caso de hoy**: los doce textos del corpus viajan como calidad B mientras A5 no esté hecha, y
     * la regla de oro solo admite A en un experimento (docs/06 §1, CLAUDE.md regla 8), así que [available]
     * vale 0 aunque la biblioteca esté llena.
     */
    data class NotEnoughTexts(
        val needed: Int,
        val available: Int,
        val genre: TextGenre,
    ) : Rejected

    /**
     * La predicción no se puede comprobar contra estos brazos ([PredictedOutcome.coherentWith]): el brazo
     * favorecido no compite, o la medida no compara nada entre ellos —los retrocesos contra el modo 1, que
     * no los cuenta—. Bloquearla sería preregistrar una predicción cuyo veredicto ya se sabe que va a ser
     * «no se puede decir».
     */
    data object IncoherentPrediction : Rejected

    /**
     * La hipótesis está en blanco. Un preregistro sin hipótesis no defiende de nada: lo que evita el «ya me
     * lo imaginaba» es haberla escrito antes de ver los números (docs/08 §2).
     */
    data object EmptyHypothesis : Rejected

    /**
     * [sessionsPerArm] no da bloques ABBA completos: el contrapeso reparte de cuatro en cuatro, así que un
     * número impar dejaría el experimento con menos sesiones de las preregistradas sin decirlo. Un 0 o un
     * negativo salen por aquí por lo mismo: no son un experimento.
     */
    data class OddSessionsPerArm(val sessionsPerArm: Int) : Rejected

    /**
     * El brazo que agrupa no cabría en su propio presupuesto a [targetWpm]: con un coste fijo de aparición
     * de [fixedCostMillis] ms el tope es [maxWpm] ([maxChunkedWpm]). Por encima, el bloque agrupado sale
     * más lento que el palabra a palabra y los dos brazos dejan de durar lo mismo, que es justo la
     * condición del experimento D.
     */
    data class WpmTooHighForGroups(
        val targetWpm: Int,
        val maxWpm: Int,
        val fixedCostMillis: Int,
    ) : Rejected

    /**
     * Un brazo agrupa y no se dijo con cuántas palabras por fijación, o se dijo una: con una palabra por
     * presentación no hay grupos ([FixationLimits.MIN_WORDS_PER_FIXATION] es el modo 2), así que D
     * compararía el modo 4 contra sí mismo y la fila no podría decir qué condición se midió.
     */
    data object MissingChunkSize : Rejected
}

/**
 * El WPM más alto al que un bloque agrupado cabe en el presupuesto de su velocidad con un coste fijo de
 * aparición de [fixedCostMillis] milisegundos.
 *
 * `RsvpPlan.grouped` reparte el bloque con `duración(grupo) = a + b·caracteres` y `b ≥ 0`, contra un
 * objetivo de `palabras × baseMillis(WPM)`. Sumando la parte de los grupos, hacen falta al menos
 * `a × grupos`, y el caso peor es que **todos** los grupos sean de una palabra —pasa siempre en los finales
 * de párrafo, que son frontera dura (docs/04 §4.2)—, así que por encima de `a ≤ baseMillis(WPM)` hay textos
 * a los que ni los grupos solos les caben. Como `baseMillis` es `60 000 / WPM`, el tope es
 * `60 000 / fixedCostMillis`: con los 80 ms de [ChunkTiming.DEFAULT_FIXED_COST_MILLIS], **750 WPM**.
 *
 * **El tope es necesario y no suficiente, y esto hay que leerlo entero.** La primera versión de este KDoc
 * afirmaba que por debajo cuadran todos los bloques «sea cual sea su texto», y es falso: con
 * `ChunkTiming.FixedPlusLinear` las pausas de frase y de párrafo van al **mismo** presupuesto fijo
 * (`GroupShape.of` las pone en `fixed[i]`, no en la parte que escala), así que un texto de frases muy
 * cortas puede no caber aunque el WPM esté por debajo del tope. Lo encontró la revisión de la capa B. Un
 * tope que sí fuera suficiente tendría que restar la pausa por palabra del caso peor —una frase por
 * palabra, 100 o 200 ms— y dejaría el tope en unos 200 WPM, rechazando experimentos que en un texto normal
 * se miden perfectamente.
 *
 * Consecuencia, y es la decisión: el tope **rechaza lo imposible** —por encima no hay texto que cuadre— y
 * el informe **dice que no filtra** por `ChunkFit.exact`, que es la otra mitad que docs/09 G63 y G93
 * dejaban abierta. Filtrarlo de verdad pediría rehacer el plan de cada lectura con su texto delante, y el
 * suelo de milisegundos por ítem seguiría sin poderse saber sin él.
 *
 * Con [ChunkTiming.Proportional] no hay coste fijo y la condición no aplica: allí se escala todo por un
 * factor, y quien llama no pregunta por el tope.
 */
fun maxChunkedWpm(fixedCostMillis: Int): Int {
    require(fixedCostMillis > 0) { "sin coste fijo de aparición no hay tope que comprobar: $fixedCostMillis" }
    // el presupuesto de un minuto, leído de donde el motor lo reparte: baseMillis(1 WPM) son 60 000 ms
    return (baseMillis(1) / fixedCostMillis).toInt()
}

/**
 * Preregistra un experimento (docs/08 §2 y §3.1): comprueba lo que no se puede deshacer, reparte las
 * plazas con [ExperimentRunner] y lo escribe todo en una transacción.
 *
 * **Qué congela la fila**, y por qué está congelado y no leído de los ajustes en cada sesión: la plantilla,
 * el nombre, la hipótesis, la predicción, el diseño y los brazos del catálogo, las sesiones por condición,
 * la semilla del reparto, el género, el WPM objetivo, las palabras por fijación, el móvil y la versión de
 * la app (docs/09 G336). El móvil, porque **un experimento vale en un solo móvil** (docs/10 §14a): el
 * refresco y el tamaño de la pantalla entran en lo que se mide. De que ningún **otro** ajuste se moviera a
 * mitad se encarga el informe, comparando los snapshots de las lecturas y diciendo cuántas divergen:
 * prevención donde define la condición, detección para lo demás.
 *
 * **Lo que no congela, y es una limitación que conviene saber**: la temporización de los grupos
 * (`chunkTimingId` y su coste fijo) sigue viviendo en los ajustes, así que el tope de [maxChunkedWpm] se
 * comprueba con la que hay puesta **ahora**. Si mañana se cambia a un coste fijo mayor, un experimento ya
 * preregistrado puede quedar por encima de su tope, y eso lo tiene que ver el informe.
 *
 * **No escribe nada cuando devuelve una negativa**, y las del formulario se comprueban antes que las de la
 * base: son lo que el lector puede arreglar en la pantalla en la que está.
 */
@Suppress("LongParameterList") // los cuatro puertos que consulta, el reparto, el reloj, los ids y las semillas
class PreregisterExperiment(
    private val experiments: ExperimentRepository,
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    /** Para saber qué trozos tienen variante curada de calidad A sin usar: sin ella no hay experimento. */
    private val curated: CuratedSource,
    private val runner: ExperimentRunner,
    private val clock: Clock,
    private val ids: IdSource,
    private val seeds: SeedSource,
) {
    private val library = ObserveLibrary(texts, sessions)

    /** Lo preregistra, o dice por qué no. */
    suspend operator fun invoke(
        experiment: NewExperiment,
        device: DeviceContext,
    ): PreregisterResult {
        val template = ExperimentCatalog.templateOf(experiment.templateId)
        val arms = template.arms.map { it.name }
        return formRejection(experiment, template, arms, groupTiming())
            ?: start(experiment, template, arms, device)
    }

    /**
     * Las negativas del formulario: lo que se puede decidir sin tocar la base, en el orden en que la
     * pantalla de docs/08 §2 pinta sus campos.
     */
    private fun formRejection(
        experiment: NewExperiment,
        template: ExperimentTemplate,
        arms: List<String>,
        timing: ChunkTiming,
    ): PreregisterResult.Rejected? = when {
        template.availability != ExperimentAvailability.RUNNABLE ->
            PreregisterResult.NotRunnable(template.id, template.availability)
        experiment.hypothesis.isBlank() -> PreregisterResult.EmptyHypothesis
        !experiment.prediction.coherentWith(arms) -> PreregisterResult.IncoherentPrediction
        experiment.sessionsPerArm <= 0 || experiment.sessionsPerArm % 2 != 0 ->
            PreregisterResult.OddSessionsPerArm(experiment.sessionsPerArm)
        else -> groupRejection(experiment, arms, timing)
    }

    /**
     * Las dos negativas del brazo que agrupa; null cuando ninguno agrupa, que es el caso de B —el modo 2
     * contra el modo 1— y el de todos los demás menos D.
     */
    private fun groupRejection(
        experiment: NewExperiment,
        arms: List<String>,
        timing: ChunkTiming,
    ): PreregisterResult.Rejected? {
        val words = experiment.chunkWordsPerFixation
        // null con Proportional, que no tiene coste fijo, y con un coste de 0, que no pone ningún tope
        val fixedCost = (timing as? ChunkTiming.FixedPlusLinear)?.fixedCostMillis?.takeIf { it > 0 }
        return when {
            !groups(arms) -> null
            words == null || words <= FixationLimits.MIN_WORDS_PER_FIXATION -> PreregisterResult.MissingChunkSize
            fixedCost != null && experiment.targetWpm > maxChunkedWpm(fixedCost) ->
                PreregisterResult.WpmTooHighForGroups(experiment.targetWpm, maxChunkedWpm(fixedCost), fixedCost)
            else -> null
        }
    }

    /**
     * Las negativas de la base, y la escritura si no hay ninguna. El corpus se mira **después** de saber
     * que no hay otro en curso: si lo hay, este experimento no se puede empezar de todas formas, y recorrer
     * la biblioteca para contar lo que no va a usar no dice nada nuevo.
     */
    private suspend fun start(
        experiment: NewExperiment,
        template: ExperimentTemplate,
        arms: List<String>,
        device: DeviceContext,
    ): PreregisterResult {
        val inProgress = experiments.runInProgress()
        val needed = ExperimentRunner.segmentsNeeded(experiment.sessionsPerArm)
        val pool = if (inProgress == null) available(experiment.genre) else emptyList()
        val rejection = when {
            inProgress != null -> PreregisterResult.AnotherInProgress(inProgress)
            pool.size < needed -> PreregisterResult.NotEnoughTexts(needed, pool.size, experiment.genre)
            else -> null
        }
        return rejection ?: write(experiment, template, arms, pool, device)
    }

    /**
     * La fila y sus plazas, en una transacción. Si [ExperimentRepository.preregister] dice que no, es que
     * había otro en curso: **manda la comprobación de dentro de la transacción** y no la de arriba, que
     * pudo leer antes de que el otro empezara.
     */
    private suspend fun write(
        experiment: NewExperiment,
        template: ExperimentTemplate,
        arms: List<String>,
        pool: List<TextSegmentRecord>,
        device: DeviceContext,
    ): PreregisterResult {
        val run = ExperimentRunRecord(
            id = ids.newId(),
            templateId = template.id,
            name = experiment.name,
            hypothesis = experiment.hypothesis,
            prediction = experiment.prediction,
            // los ejecutables tienen diseño; A, que no lo tiene, ya salió por NotRunnable
            design = checkNotNull(template.design) { "un experimento sin diseño no se preregistra: ${template.id}" },
            arms = arms,
            plannedSessionsPerArm = experiment.sessionsPerArm,
            textAssignmentSeed = seeds.nextSeed(),
            genre = experiment.genre,
            targetWpm = experiment.targetWpm,
            // null si ningún brazo agrupa, diga lo que diga el formulario: la fila describe la condición
            chunkWordsPerFixation = experiment.chunkWordsPerFixation.takeIf { groups(arms) },
            deviceModel = device.deviceModel,
            appVersionCode = device.appVersionCode,
            startedAt = clock.instant(),
            endedAt = null,
            conclusion = null,
        )
        val slots = runner.plan(run.id, arms, experiment.sessionsPerArm, pool, run.textAssignmentSeed)
        return if (experiments.preregister(run, slots)) {
            PreregisterResult.Preregistered(run, slots)
        } else {
            PreregisterResult.AnotherInProgress(experiments.runInProgress())
        }
    }

    /**
     * Los trozos entre los que repartir: del corpus curado, del género pedido, **nunca leídos**, no
     * reservados para otra medida y con alguna variante de calidad A sin usar (docs/06 §1, CLAUDE.md regla
     * 8). Con el corpus de hoy la lista sale **vacía**, y la negativa lo dice con las dos cifras.
     *
     * **Un trozo por texto**, el único que tiene un texto del corpus (docs/06 §2.2): así ningún
     * experimento lee dos trozos del mismo texto, que metería el recuerdo del texto dentro de la
     * comparación. Un texto curado con varios trozos —que hoy no existe— se queda fuera en vez de aportar
     * uno, igual que en la línea base.
     *
     * «Nunca leído» es sin **ninguna** lectura empezada, como en la línea base: media lectura contamina el
     * texto como medida igual que una entera. Y no hace falta descontar lo que otro experimento tenga
     * reservado ([ExperimentRepository.reservedSegmentIds]): si hay uno en curso este no se preregistra, y
     * lo que un experimento cerrado dejó sin leer vuelve a estar libre.
     *
     * `trainable` deja fuera los reservados para la línea base y para la transferencia: su nombre habla de
     * entrenar, pero lo que dice es que no están reservados para otra medida, y un experimento tampoco los
     * puede gastar.
     */
    private suspend fun available(genre: TextGenre): List<TextSegmentRecord> = library().first()
        .filter { it.text.source == TextSource.CURATED && it.text.genre == genre }
        .filter { it.text.trainable && it.lastReadAt == null }
        .mapNotNull { entry -> texts.segments(entry.text.id, SegmentKind.CHUNK).singleOrNull() }
        .filter { curated.findUnused(it) != null }

    /**
     * La temporización de los grupos que hay puesta ahora ([SessionConfigSnapshot.groupTiming]), que es la
     * que va a usar el lector. El snapshot es de paso y solo se le pregunta eso: el léxico no entra en la
     * temporización, y por eso va con su centinela.
     */
    private suspend fun groupTiming(): ChunkTiming {
        val prefs = settings.preferences.first().coherent()
        return SessionConfigSnapshot.of(prefs, lexiconId = NO_LEXICON, orpAbSeed = null).groupTiming()
    }

    private companion object {
        /** El centinela de «sin lista de frecuencias»: el snapshot de paso no mide ninguna dificultad. */
        const val NO_LEXICON = "NONE"

        /** Si alguno de los brazos agrupa palabras: el modo 4, que es el único que lo hace (docs/04 §4). */
        fun groups(arms: List<String>): Boolean = ReadingMode.CHUNKED.name in arms
    }
}
