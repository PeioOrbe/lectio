package app.lectio.qgen.remote

import app.lectio.core.model.QuestionType
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.SummaryLevel
import app.lectio.qgen.api.BookQuestionModel
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.ConnectionProbe
import app.lectio.qgen.api.DigestPart
import app.lectio.qgen.api.DigestRequest
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.ModelDigest
import app.lectio.qgen.api.ModelOutcome
import app.lectio.qgen.api.QuestionQualityGate
import app.lectio.qgen.api.RemoteModelTarget
import kotlinx.serialization.json.JsonObject

/**
 * [BookQuestionModel] sobre un Ollama en el PC del usuario (docs/10 §145–§148): resume cada trozo leído,
 * luego cada capítulo y el libro desde esos resúmenes, y escribe con cada resumen una o dos preguntas.
 *
 * **Qué se envía** (docs/10 §148b): por un trozo, su cuerpo y los resúmenes de hasta tres anteriores de su
 * capítulo; por un capítulo o el libro, solo resúmenes. Nunca el libro entero, y nunca se registra en el
 * log el texto de un trozo: aquí no se registra nada.
 *
 * **Cada pregunta pasa**, en este orden (D18 y D19 del contrato de la fase 9): (a) un tipo de los tres;
 * (b) cuatro opciones con la correcta entre 0 y 3; (c) las opciones sin la marca de su posición; (d) el
 * filtro de trivialidades; (e) un enunciado no repetido; (f) en un trozo, la evidencia —ninguna en
 * `MAIN_IDEA` (docs/06 §2.2), y una inferencia o una causa cuya cita no aparece en el trozo se tira—;
 * (g) la puerta de calidad de docs/06 §3.3; y (h) la segunda llamada que comprueba la clave. Lo que cae se
 * cuenta por su motivo en `ModelDigest.discarded`. Las de capítulo y de libro no llevan evidencia.
 *
 * **Nunca se guarda una pregunta sin comprobar**: si la llamada que comprueba una clave no se puede hacer
 * por algo que no es de la fila —el PC, la red, el modelo o el servidor—, la unidad entera vuelve con el
 * resultado de esa llamada, tal cual ([ModelOutcome.Unreachable] con su `reachedServer`,
 * [ModelOutcome.ModelMissing] o [ModelOutcome.ServerIncompatible]), y la fila espera sin gastar intento.
 *
 * Un fallo de red no se lanza, sale como resultado; lo único que se propaga es la cancelación, que cierra
 * la conexión en curso (regla 4).
 */
class OllamaBookQuestionModel internal constructor(private val transport: OllamaTransport) : BookQuestionModel {

    /** El de la app: `HttpURLConnection`, sin biblioteca de red nueva. */
    constructor() : this(UrlConnectionTransport())

    private val screen = QuestionScreen(KeyVerifier(transport))
    private val condenser = PartsCondenser(transport)

    override suspend fun digestChunk(
        target: RemoteModelTarget,
        request: ChunkDigestRequest,
    ): ModelOutcome = when (val access = accessOf(target)) {
        is Access.Refused -> access.outcome
        is Access.Open -> when (val fit = PromptBudget.fitChunk(request)) {
            is ChunkFit.TooLong -> ModelOutcome.TooLong(fit.estimatedTokens, fit.budgetTokens)
            is ChunkFit.Fits -> summarize(
                unit = DigestUnit(
                    endpoint = access.endpoint,
                    model = target.model,
                    level = SummaryLevel.CHUNK,
                    source = request.body,
                    segmentHash = request.segmentHash,
                    attempt = request.attempt,
                ),
                system = Prompts.system(request.language),
                user = fit.user,
                schema = Prompts.CHUNK_SCHEMA,
            )
        }
    }

    override suspend fun digest(
        target: RemoteModelTarget,
        request: DigestRequest,
    ): ModelOutcome = when (val access = accessOf(target)) {
        is Access.Refused -> access.outcome
        is Access.Open -> digestAt(access.endpoint, target.model, request)
    }

    /**
     * «Probar conexión»: `GET /api/version`, que tiene que traer `version`, y `GET /api/tags`, donde se busca
     * el modelo por su nombre exacto o, si no lleva etiqueta, con `:latest` detrás, que es como lo guarda
     * Ollama (`gemma4` es `gemma4:latest`). No envía texto.
     */
    override suspend fun probe(target: RemoteModelTarget): ConnectionProbe {
        val endpoint = RemoteEndpoint.parse(target.serverUrl)
        return when {
            endpoint == null -> ConnectionProbe.InvalidAddress
            !endpoint.isAllowed -> ConnectionProbe.NotAllowed(endpoint.host)
            else -> probeAt(endpoint, target.model)
        }
    }

    /**
     * Un capítulo o el libro. Si sus partes no caben, se condensan antes por lotes ([PartsCondenser]); la
     * verificación de las claves usa como fuente los resúmenes que sí se enviaron.
     */
    private suspend fun digestAt(
        endpoint: RemoteEndpoint,
        model: String,
        request: DigestRequest,
    ): ModelOutcome {
        val system = Prompts.system(request.language)
        return when (val fitted = condenser.fit(CondenseCall(endpoint, model, request, system))) {
            is Fitted.Failed -> fitted.outcome
            is Fitted.Parts -> summarize(
                unit = DigestUnit(
                    endpoint = endpoint,
                    model = model,
                    level = request.level,
                    source = fitted.parts.joinToString("\n\n") { it.summary },
                    segmentHash = request.segmentHash,
                    attempt = request.attempt,
                ),
                system = system,
                user = Prompts.digest(request, fitted.parts),
                schema = Prompts.DIGEST_SCHEMA,
            )
        }
    }

    /** La llamada que resume y pregunta, con la semilla de su unidad. */
    private suspend fun summarize(
        unit: DigestUnit,
        system: String,
        user: String,
        schema: JsonObject,
    ): ModelOutcome {
        val seed = Seeds.of(unit.segmentHash, unit.level, unit.attempt)
        val request = chatRequest(unit.model, system, user, schema, ChatOptions.digest(seed))
        return when (val reply = transport.chat(unit.endpoint, request, OllamaLimits.CHAT_READ_TIMEOUT_MS)) {
            is ChatReply.Failed -> reply.outcome
            is ChatReply.Answered -> judged(unit, reply)
        }
    }

    /** El resumen tiene que existir y no pasar del doble de su límite; luego, la criba de las preguntas. */
    private suspend fun judged(
        unit: DigestUnit,
        reply: ChatReply.Answered,
    ): ModelOutcome {
        val digest = DigestParser.parse(reply.content, withQuote = unit.withQuote)
        val summary = digest?.summary?.trim().orEmpty()
        return when {
            digest == null -> ModelOutcome.Unusable(MALFORMED_JSON)
            summary.isEmpty() -> ModelOutcome.Unusable(EMPTY_SUMMARY)
            wordsIn(summary) > unit.summaryWords * TOO_LONG_FACTOR -> ModelOutcome.Unusable(SUMMARY_TOO_LONG)
            else -> screen.screened(unit, digest, summary, reply.response.model.ifBlank { unit.model })
        }
    }

    private suspend fun probeAt(
        endpoint: RemoteEndpoint,
        model: String,
    ): ConnectionProbe = try {
        val reply = transport.get(endpoint, VERSION_PATH, OllamaLimits.PROBE_READ_TIMEOUT_MS)
        val version = if (reply.status in HTTP_OK) decodeOrNull(VersionResponse.serializer(), reply.body) else null
        val known = version?.version?.trim().orEmpty()
        when {
            known.isEmpty() -> ConnectionProbe.NotOllama(detailOf(reply, NO_VERSION))
            else -> modelsAt(endpoint, model, known)
        }
    } catch (e: TransportFailure) {
        e.toProbe()
    }

    private suspend fun modelsAt(
        endpoint: RemoteEndpoint,
        model: String,
        version: String,
    ): ConnectionProbe {
        val reply = transport.get(endpoint, TAGS_PATH, OllamaLimits.PROBE_READ_TIMEOUT_MS)
        val tags = if (reply.status in HTTP_OK) decodeOrNull(TagsResponse.serializer(), reply.body) else null
        val found = tags?.let { modelIn(it, model) }
        return when {
            tags == null -> ConnectionProbe.NotOllama(detailOf(reply, NO_MODEL_LIST))
            found != null -> ConnectionProbe.Ready(version, found)
            else -> ConnectionProbe.ModelMissing(version, model, tags.models.map { it.name })
        }
    }
}

/**
 * Una unidad de la cola en camino: a qué servidor, con qué modelo, de qué nivel, sobre qué fuente —el
 * cuerpo del trozo, o los resúmenes de un capítulo o del libro— y con qué semilla.
 */
private class DigestUnit(
    val endpoint: RemoteEndpoint,
    val model: String,
    val level: SummaryLevel,
    val source: String,
    val segmentHash: String,
    val attempt: Int,
) {
    /** Solo un trozo tiene texto del que citar. */
    val withQuote: Boolean get() = level == SummaryLevel.CHUNK

    val summaryWords: Int
        get() = when (level) {
            SummaryLevel.CHUNK -> OllamaLimits.CHUNK_SUMMARY_WORDS
            SummaryLevel.CHAPTER -> OllamaLimits.CHAPTER_SUMMARY_WORDS
            SummaryLevel.BOOK -> OllamaLimits.BOOK_SUMMARY_WORDS
        }
}

/** Qué le pasa a una pregunta en la criba. */
private sealed interface Screened {

    /** Pasa, o pasa lo que se ha mirado hasta ahora. */
    data class Kept(val question: GeneratedQuestion) : Screened

    data class Dropped(val reason: String) : Screened

    /** La verificación no se pudo hacer por algo que no es de la fila: la unidad entera espera con [outcome]. */
    data class Lost(val outcome: ModelOutcome) : Screened
}

/** Los pasos (a)–(h) de cada pregunta, en orden. */
private class QuestionScreen(private val verifier: KeyVerifier) {

    suspend fun screened(
        unit: DigestUnit,
        digest: RawDigest,
        summary: String,
        answeredBy: String,
    ): ModelOutcome {
        val discarded = sortedMapOf<String, Int>()
        if (digest.unreadable > 0) discarded[RemoteRejection.MALFORMED.name] = digest.unreadable
        val kept = mutableListOf<GeneratedQuestion>()
        val stems = mutableSetOf<String>()
        var lost: ModelOutcome? = null
        for ((index, raw) in digest.questions.withIndex()) {
            if (lost != null) break
            when (val step = screenOne(unit, index, raw, stems)) {
                is Screened.Kept -> kept += step.question
                is Screened.Dropped -> discarded[step.reason] = (discarded[step.reason] ?: 0) + 1
                is Screened.Lost -> lost = step.outcome
            }
        }
        val done = ModelOutcome.Done(ModelDigest(summary, kept, answeredBy, Prompts.VERSION, discarded))
        return lost ?: done
    }

    private suspend fun screenOne(
        unit: DigestUnit,
        index: Int,
        raw: RawQuestion,
        stems: MutableSet<String>,
    ): Screened = when (val candidate = candidateOf(unit, raw, stems)) {
        is Screened.Kept -> verified(unit, index, candidate.question)
        else -> candidate
    }

    /** (a)–(c), que son la forma. */
    private fun candidateOf(
        unit: DigestUnit,
        raw: RawQuestion,
        stems: MutableSet<String>,
    ): Screened = when (val shaped = DigestParser.shape(raw)) {
        is ShapedQuestion.Rejected -> Screened.Dropped(shaped.why.name)
        is ShapedQuestion.Ready -> checked(unit, shaped, stems)
    }

    /** (d)–(g). El enunciado cuenta como visto en cuanto llega a (e), aunque luego caiga. */
    private fun checked(
        unit: DigestUnit,
        q: ShapedQuestion.Ready,
        stems: MutableSet<String>,
    ): Screened {
        val trivia = TriviaFilter.reject(q.options)
        val needsEvidence = unit.withQuote && q.type != QuestionType.MAIN_IDEA
        val evidence = if (needsEvidence) QuoteLocator.locate(unit.source, q.quote.orEmpty()) else null
        return when {
            trivia != null -> Screened.Dropped(trivia.name)
            !stems.add(stemKey(q.stem)) -> Screened.Dropped(RemoteRejection.DUPLICATE_STEM.name)
            needsEvidence && evidence == null -> Screened.Dropped(RemoteRejection.QUOTE_NOT_FOUND.name)
            else -> gated(GeneratedQuestion(q.type, q.stem, q.options, q.correct, evidence?.start, evidence?.end))
        }
    }

    private fun gated(question: GeneratedQuestion): Screened =
        QuestionQualityGate.reject(question)?.let { Screened.Dropped(it.name) } ?: Screened.Kept(question)

    /** (h). La semilla del barajado lleva la posición de la pregunta en la respuesta del modelo. */
    private suspend fun verified(
        unit: DigestUnit,
        index: Int,
        question: GeneratedQuestion,
    ): Screened {
        val seed = Seeds.of(unit.segmentHash, unit.level, VERIFY_TAG, index, unit.attempt)
        return when (val verdict = verifier.verify(unit.endpoint, unit.model, unit.source, question, seed)) {
            VerifyResult.Agrees -> Screened.Kept(question)
            VerifyResult.Disagrees -> Screened.Dropped(RemoteRejection.KEY_MISMATCH.name)
            VerifyResult.Unusable -> Screened.Dropped(RemoteRejection.VERIFY_UNUSABLE.name)
            is VerifyResult.Waiting -> Screened.Lost(verdict.outcome)
        }
    }
}

/** Todo lo que hace falta para condensar las partes de un capítulo o del libro. */
private class CondenseCall(
    val endpoint: RemoteEndpoint,
    val model: String,
    val request: DigestRequest,
    val system: String,
)

/** Las partes que caben, o por qué no se consiguió. */
private sealed interface Fitted {

    data class Parts(val parts: List<DigestPart>) : Fitted

    data class Failed(val outcome: ModelOutcome) : Fitted
}

/**
 * Una parte con el tramo de partes originales que resume, desde 0: una original es `first == last`, y una
 * condensada se etiqueta «Partes a–b» con ese tramo, contado desde 1.
 */
private class Span(
    val first: Int,
    val last: Int,
    val part: DigestPart,
)

/**
 * Un capítulo o un libro cuyas partes no caben en el contexto se condensa **por lotes** (D21 del contrato
 * de la fase 9): llamadas intermedias, sin preguntas, que juntan resúmenes consecutivos en uno. Cada lote
 * es el más largo que cabe en su propia llamada, y una parte que ya no cabe con ninguna vecina pasa sola.
 * Como mucho [OllamaLimits.MAX_CONDENSE_ROUNDS] rondas; si aun así no cabe, o si una ronda ya no puede
 * juntar nada, es [ModelOutcome.TooLong].
 *
 * Solo se condensan resúmenes: el modelo sigue sin ver ningún texto (docs/10 §148b).
 */
private class PartsCondenser(private val transport: OllamaTransport) {

    suspend fun fit(call: CondenseCall): Fitted {
        var spans = call.request.parts.mapIndexed { index, part -> Span(index, index, part) }
        var round = 0
        var failure: ModelOutcome? = null
        while (failure == null && !fits(call, spans)) {
            if (round == OllamaLimits.MAX_CONDENSE_ROUNDS) {
                failure = tooLong(call, spans)
            } else {
                when (val next = condenseRound(call, spans, round)) {
                    is Round.Failed -> failure = next.outcome
                    is Round.Condensed -> spans = next.spans
                }
                round++
            }
        }
        return failure?.let { Fitted.Failed(it) } ?: Fitted.Parts(spans.map { it.part })
    }

    /** Una ronda: los lotes, y cada uno de dos partes o más condensado en una. */
    private suspend fun condenseRound(
        call: CondenseCall,
        spans: List<Span>,
        round: Int,
    ): Round {
        val batches = batchesOf(call, spans)
        val next = mutableListOf<Span>()
        var failure: ModelOutcome? = if (batches.all { it.size == 1 }) tooLong(call, spans) else null
        for ((batchIndex, batch) in batches.withIndex()) {
            if (failure != null) break
            val request = call.request
            val seed = Seeds.of(request.segmentHash, request.level, CONDENSE_TAG, round, batchIndex, request.attempt)
            when (val merged = merged(call, batch, seed)) {
                is Merge.Done -> next += merged.span
                is Merge.Failed -> failure = merged.outcome
            }
        }
        return failure?.let { Round.Failed(it) } ?: Round.Condensed(next)
    }

    private suspend fun merged(
        call: CondenseCall,
        batch: List<Span>,
        seed: Int,
    ): Merge {
        if (batch.size == 1) return Merge.Done(batch.single())
        val user = Prompts.condense(batch.map { it.part }, call.request.level)
        val request = chatRequest(call.model, call.system, user, Prompts.CONDENSE_SCHEMA, ChatOptions.digest(seed))
        return when (val reply = transport.chat(call.endpoint, request, OllamaLimits.CHAT_READ_TIMEOUT_MS)) {
            is ChatReply.Failed -> Merge.Failed(reply.outcome)
            is ChatReply.Answered -> mergedFrom(reply.content, batch)
        }
    }

    private fun mergedFrom(
        content: String,
        batch: List<Span>,
    ): Merge {
        val summary = DigestParser.summaryOf(content)?.trim()
        val first = batch.first().first
        val last = batch.last().last
        return when {
            summary == null -> Merge.Failed(ModelOutcome.Unusable(CONDENSE + MALFORMED_JSON))
            summary.isEmpty() -> Merge.Failed(ModelOutcome.Unusable(CONDENSE + EMPTY_SUMMARY))
            wordsIn(summary) > OllamaLimits.CONDENSE_SUMMARY_WORDS * TOO_LONG_FACTOR ->
                Merge.Failed(ModelOutcome.Unusable(CONDENSE + SUMMARY_TOO_LONG))
            else -> Merge.Done(Span(first, last, DigestPart("Partes ${first + 1}–${last + 1}", summary)))
        }
    }

    /** Lotes consecutivos, cada uno el más largo que cabe en una llamada de condensar. */
    private fun batchesOf(
        call: CondenseCall,
        spans: List<Span>,
    ): List<List<Span>> {
        val batches = mutableListOf<MutableList<Span>>()
        for (span in spans) {
            val current = batches.lastOrNull()
            if (current != null && fitsCondensed(call, current + span)) {
                current += span
            } else {
                batches += mutableListOf(span)
            }
        }
        return batches
    }

    private fun fitsCondensed(
        call: CondenseCall,
        batch: List<Span>,
    ): Boolean = PromptBudget.fits(call.system, Prompts.condense(batch.map { it.part }, call.request.level))

    private fun fits(
        call: CondenseCall,
        spans: List<Span>,
    ): Boolean = PromptBudget.fits(call.system, Prompts.digest(call.request, spans.map { it.part }))

    private fun tooLong(
        call: CondenseCall,
        spans: List<Span>,
    ): ModelOutcome = ModelOutcome.TooLong(
        estimatedTokens = PromptBudget.estimate(call.system, Prompts.digest(call.request, spans.map { it.part })),
        budgetTokens = OllamaLimits.INPUT_BUDGET_TOKENS,
    )

    private sealed interface Round {
        data class Condensed(val spans: List<Span>) : Round

        data class Failed(val outcome: ModelOutcome) : Round
    }

    private sealed interface Merge {
        data class Done(val span: Span) : Merge

        data class Failed(val outcome: ModelOutcome) : Merge
    }
}

/** El servidor al que se puede hablar, o el resultado que lo impide. */
private sealed interface Access {

    data class Open(val endpoint: RemoteEndpoint) : Access

    data class Refused(val outcome: ModelOutcome) : Access
}

/**
 * La política de red, otra vez y antes de nada (regla 7): la cola solo llama con un destino que
 * `RemoteModelAccess` ha dado por bueno, pero el adaptador no se fía de quien llama. Una dirección que no se
 * entiende sale como [ModelOutcome.NotAllowed] y no como un fallo de contenido: es un ajuste, no culpa de la
 * fila, y no debe gastarle intentos.
 */
private fun accessOf(target: RemoteModelTarget): Access {
    val endpoint = RemoteEndpoint.parse(target.serverUrl)
    return when {
        endpoint == null -> Access.Refused(ModelOutcome.NotAllowed(target.serverUrl))
        !endpoint.isAllowed -> Access.Refused(ModelOutcome.NotAllowed(endpoint.host))
        else -> Access.Open(endpoint)
    }
}

private fun wordsIn(text: String): Int = text.split(WHITESPACE).count { it.isNotEmpty() }

/** Dos enunciados son el mismo si solo cambian las mayúsculas o los blancos. */
private fun stemKey(stem: String): String =
    stem.lowercase().split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

/** El nombre exacto, o con `:latest` si no lleva etiqueta, en el nombre o en el modelo de cada entrada. */
private fun modelIn(
    tags: TagsResponse,
    model: String,
): String? {
    val wanted = listOf(model) + if (TAG_SEPARATOR in model) emptyList() else listOf(model + LATEST)
    val entry = wanted.firstNotNullOfOrNull { name -> tags.models.firstOrNull { it.name == name || it.model == name } }
    return entry?.name
}

/** Un fallo de transporte, como lo dice «Probar conexión». */
private fun TransportFailure.toProbe(): ConnectionProbe = when (this) {
    is TransportFailure.Unreachable -> ConnectionProbe.Unreachable(reason)
    is TransportFailure.NotAllowed -> ConnectionProbe.NotAllowed(host)
}

/** Qué contestó lo que no es un Ollama: su estado HTTP, o [fallback] si contestó 2xx con otra cosa. */
private fun detailOf(
    reply: HttpReply,
    fallback: String,
): String = if (reply.status in HTTP_OK) fallback else "HTTP ${reply.status}"

private val WHITESPACE = Regex("""\s+""")

/** Una respuesta de más del doble del límite que pide el prompt no es un resumen. */
private const val TOO_LONG_FACTOR = 2

private const val MALFORMED_JSON = "MALFORMED_JSON"
private const val EMPTY_SUMMARY = "EMPTY_SUMMARY"
private const val SUMMARY_TOO_LONG = "SUMMARY_TOO_LONG"
private const val CONDENSE = "CONDENSE_"
private const val NO_VERSION = "NO_VERSION"
private const val NO_MODEL_LIST = "NO_MODEL_LIST"
private const val VERIFY_TAG = "verify"
private const val CONDENSE_TAG = "condense"
private const val TAG_SEPARATOR = ':'
private const val LATEST = ":latest"
