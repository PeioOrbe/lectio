package app.lectio.domain

import app.lectio.core.model.TextGenre
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.difficulty.difficultyScore
import app.lectio.engine.ingest.ChangedSpan
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.ingest.ExtractionQuality
import app.lectio.engine.ingest.ExtractionQualityReport
import app.lectio.engine.ingest.PipelineResult
import app.lectio.engine.ingest.cleaners.CharacterNormalizer
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Tokenizer

/** Lo que la pantalla de revisión deja decidir al usuario (docs/05 §4). */
data class ReviewChoices(
    /** Limpiadores apagados, por su id de `CleanerIds`. */
    val disabledCleaners: Set<String> = emptySet(),
    /**
     * Decisión del usuario por cada unión de palabras cortadas (`ChangedSpan.key` del limpiador de
     * guiones): true = unir, false = conservar el guion. Confirmar en bloque las dudosas es poner a
     * true todas las de [ReviewSnapshot.pendingJoins] (docs/10 §62b).
     */
    val hyphenDecisions: Map<String, Boolean> = emptyMap(),
    /**
     * El texto editado a mano, en el formato de `EditableText` (títulos como líneas `#`); null = el
     * que sale de la cadena. Si hay texto editado, apagar o encender un limpiador lo descarta: la
     * pantalla lo avisa antes.
     */
    val editedText: String? = null,
)

/** Todo lo que la revisión enseña, recalculado con cada cambio de [ReviewChoices]. */
data class ReviewSnapshot(
    val choices: ReviewChoices,
    /** La cadena, con lo que quitó y cambió cada limpiador (también los apagados, sin resultado). */
    val pipeline: PipelineResult,
    /**
     * El texto que se guardaría: el de la cadena o, si hay [ReviewChoices.editedText], el editado,
     * con las notas y la bibliografía de la cadena.
     */
    val composed: ComposedText,
    /** [composed] en el formato del editor, para abrirlo. */
    val editable: String,
    val metrics: TextMetrics,
    /** 0..1 (docs/04 §5.3). */
    val difficultyScore: Double,
    /** docs/05 §7: se enseña en la revisión y, si es baja, se avisa (§7) y la sesión se marca. */
    val quality: ExtractionQualityReport,
    /** La propuesta de la heurística de género (docs/10 §71b); el usuario la confirma o la cambia. */
    val suggestedGenre: TextGenre,
    /** Los capítulos y trozos que se guardarían. */
    val plan: SegmentPlan,
    /** Uniones dudosas sin aplicar (confianza < 0,7 y sin decisión): el «⚠ N uniones dudosas». */
    val pendingJoins: List<ChangedSpan>,
)

/**
 * La revisión de un documento extraído (docs/05 §4), antes de guardarlo. Guarda el documento tal
 * como salió del extractor y, para cada juego de [ReviewChoices], ejecuta la cadena entera desde él
 * ([StandardCleaning]), compone el texto, lo mide y lo trocea. Es Kotlin puro y no guarda nada: lo
 * guarda `ImportDocument.save`.
 *
 * [evaluate] es CPU pura y puede tardar en un libro entero: quien lo llama lo hace fuera del hilo
 * principal. Todo lo que hace es lineal en el tamaño del documento (la cadena, la composición, el
 * tokenizador, las medidas y el troceado), y la cadena de la última llamada se reutiliza si solo
 * cambió el texto editado: editar a mano no vuelve a limpiar un libro de 300 páginas.
 */
class DocumentReview(
    val extracted: DocumentModel,
    /** Lo que se sabía del fichero al abrirlo; null en un texto que no viene de un fichero. */
    val info: DocumentInfo?,
    val ref: DocumentRef?,
    /** Las páginas elegidas (índices desde 0); null = todas. */
    val pages: Set<Int>?,
    private val profile: LanguageProfile,
    private val chunkConfig: ChunkConfig,
) {
    /** La cadena de la última evaluación, con las decisiones que la produjeron. */
    @Volatile
    private var lastRun: PipelineRun? = null

    fun evaluate(choices: ReviewChoices = ReviewChoices()): ReviewSnapshot {
        val pipeline = pipelineFor(choices)
        val fromPipeline = DocumentComposer.compose(pipeline.cleaned)
        val composed = choices.editedText?.let { edited ->
            // el editor no pasa por la cadena: lo que se escribe a mano se normaliza igual (§3.1)
            EditableText.parse(normalizeLines(edited))
                .copy(footnotes = fromPipeline.footnotes, bibliography = fromPipeline.bibliography)
        } ?: fromPipeline
        val body = composed.body
        val tokens = Tokenizer(profile).tokenize(body)
        val metrics = TextMetrics.of(body, tokens, profile.lexicon)
        return ReviewSnapshot(
            choices = choices,
            pipeline = pipeline,
            composed = composed,
            editable = EditableText.from(composed),
            metrics = metrics,
            difficultyScore = difficultyScore(metrics),
            quality = ExtractionQuality.measure(composed, tokens, profile.lexicon::contains),
            suggestedGenre = GenreHeuristic.suggest(body, tokens, metrics),
            plan = SegmentPlanner.plan(composed, tokens, profile.lexicon, chunkConfig),
            pendingJoins = pipeline.step(CleanerIds.HYPHENATION)?.result?.changed.orEmpty()
                .filter { !it.applied && it.key !in choices.hyphenDecisions },
        )
    }

    private fun pipelineFor(choices: ReviewChoices): PipelineResult {
        val key = choices.disabledCleaners to choices.hyphenDecisions
        lastRun?.takeIf { it.key == key }?.let { return it.result }
        val result = StandardCleaning.pipeline(profile.lexicon, choices.hyphenDecisions)
            .run(extracted, choices.disabledCleaners)
        lastRun = PipelineRun(key, result)
        return result
    }

    private class PipelineRun(
        val key: Pair<Set<String>, Map<String, Boolean>>,
        val result: PipelineResult,
    )

    private companion object {
        /**
         * Cada línea del texto editado por [CharacterNormalizer], como la cadena hace con cada línea
         * del documento. Son párrafos y no renglones cortados: el guion blando final no se conserva.
         */
        fun normalizeLines(edited: String): String =
            edited.lines().joinToString("\n") { CharacterNormalizer.normalize(it, endsLine = false) }
    }
}
