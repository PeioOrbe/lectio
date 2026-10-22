package app.lectio.feature.home

import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.ui.cover.CoverArt
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.text.toLabel
import app.lectio.domain.BookProgress
import app.lectio.domain.LibraryEntry
import app.lectio.domain.TextOverview
import app.lectio.domain.readPastSuggestion
import app.lectio.engine.adaptive.LevelDefinition

/**
 * De la biblioteca, la sesión abierta y el nivel vigente a lo que pinta el inicio (docs/07 §8). Es
 * una función pura: toda la lógica del inicio vive aquí y se prueba sin dominio ni Compose.
 */
internal object HomeMapping {
    /** Tres textos: el inicio no es la biblioteca (docs/07 §8). */
    const val RECENT_LIMIT = 3

    /**
     * @param progress la ficha del texto con el que se sigue ([continueCandidate]), con su marcador y su
     *   lugar en el libro (`ObserveBookProgress`); null sin candidato.
     * @param resumable la sesión que se puede retomar, con su progreso si tiene plan ([OpenSession]).
     * @param covers las portadas reales ya encontradas, por `contentHash` (`CoverLookup`, G666); un texto que no
     *   está pinta la generada.
     */
    @Suppress("LongParameterList") // lo que junta el inicio, cada cosa con su nombre
    fun state(
        entries: List<LibraryEntry>,
        progress: BookProgress?,
        resumable: OpenSession?,
        currentLevel: LevelDefinition? = null,
        recentLimit: Int = RECENT_LIMIT,
        covers: Map<String, String> = emptyMap(),
    ): HomeUiState = HomeUiState(
        loading = false,
        train = currentLevel?.let(::TrainCard),
        resume = resumeCard(resumable?.session?.takeIf { it.planKind == SessionPlanKind.READING }, entries),
        resumePlan = resumable?.let(::planResumeCard),
        continueReading = continueCard(progress, covers),
        recent = entries.take(recentLimit).map { it.toRecent(covers) },
    )

    /**
     * Los textos cuya portada pinta el inicio (G658, G666): el de «Seguir leyendo» y los [recentLimit]
     * recientes, sin repetir ninguno. Son los únicos por los que el ViewModel pregunta a `CoverLookup`.
     */
    fun coverTexts(
        entries: List<LibraryEntry>,
        recentLimit: Int = RECENT_LIMIT,
    ): List<TextRecord> = (listOfNotNull(continueCandidate(entries)) + entries.take(recentLimit))
        .map { it.text }
        .distinctBy { it.contentHash }

    /**
     * La tarjeta de una sesión con plan: qué es y el paso que toca. Una sesión de un texto no la tiene
     * —la suya es [ResumeCard]—, ni una con plan cuyo progreso no se pudo leer (se cerró entre medias).
     */
    private fun planResumeCard(open: OpenSession): PlanResumeCard? {
        val session = open.session
        val progress = open.progress
        return if (progress == null || session.planKind == SessionPlanKind.READING) {
            null
        } else {
            PlanResumeCard(
                sessionId = session.id,
                kind = session.planKind,
                nextStep = progress.nextStepIndex?.let { it + 1 },
                stepCount = progress.stepCount.takeIf { progress.nextStepIndex != null },
            )
        }
    }

    /**
     * El texto de «Seguir leyendo»: el propio leído más recientemente que no esté terminado. Se elige por
     * [LibraryEntry.lastReadAt] y no por el orden de la lista, que también tiene en cuenta cuándo se
     * importó: un texto importado hoy y sin abrir no es «seguir leyendo».
     *
     * Se saltan los textos sin trozos: los de la fase 1 se guardaron sin trocear y su ficha no propone
     * ninguno, así que quedarse con uno de ellos —que es lo que hay el día del salto de fase— dejaría
     * al inicio sin tarjeta habiendo otros textos a medias.
     *
     * **Y los curados** (G658): uno empezado y sin terminar ya gastó su primera lectura, y seguirlo lo volvería
     * a empezar desde la palabra 0 y lo mediría con ventaja (G669). Lo que se puede hacer con él lo dice el
     * corpus de la biblioteca. Todo reservado es curado, así que tampoco sale.
     */
    fun continueCandidate(entries: List<LibraryEntry>): LibraryEntry? = entries
        .filter { it.lastReadAt != null && !it.finished && it.chunkCount > 0 && !it.text.isCurated }
        .maxByOrNull { requireNotNull(it.lastReadAt) }

    /**
     * Una sesión sin texto (la calibración no deja ninguna, pero los ejercicios de la fase 4 sí) no se retoma.
     *
     * Retomarla sigue de corrido (fase 9) si es una lectura libre, sin nivel, de un texto propio: una del
     * programa va al cuestionario al cerrarse, y un texto curado se lee trozo a trozo (docs/06 §2.5). Si el
     * texto ya no está en la biblioteca no se sabe si era curado, y se retoma trozo a trozo, que es lo de
     * siempre. Es lo que se **pide**: el lector lo vuelve a decidir con el texto delante.
     */
    private fun resumeCard(
        session: SessionRecord?,
        entries: List<LibraryEntry>,
    ): ResumeCard? {
        val textId = session?.textId ?: return null
        val text = entries.firstOrNull { it.text.id == textId }?.text
        return ResumeCard(
            sessionId = session.id,
            textId = textId,
            title = text?.title,
            wordsRead = session.wordsPresented,
            continuous = session.plannedBy == SessionOrigin.FREE &&
                session.levelId == null &&
                text != null &&
                !text.isCurated,
        )
    }

    /**
     * Sin trozo que proponer —el texto está terminado o no está troceado— no hay tarjeta, y de un curado
     * tampoco (G658): la regla de [continueCandidate] se repite aquí para que no dependa de quién elige el texto.
     *
     * La tarjeta lleva el lugar del libro con la palabra del marcador, que es donde aterrizan las páginas y el
     * RSVP de corrido. Ese lugar nunca dice «terminado» aquí: si hay tarjeta es que queda algún trozo sin
     * leer, y `BookContext.placeAt` da «terminado» al llegar al final del último trozo aunque falte alguno
     * de antes. El libro está terminado cuando lo están todos sus trozos (H13), la misma regla que el
     * resumen de la tanda del lector.
     */
    @Suppress("ReturnCount") // sin progreso, de un curado o sin trozo que seguir no hay tarjeta: salidas tempranas
    private fun continueCard(
        progress: BookProgress?,
        covers: Map<String, String>,
    ): ContinueCard? {
        val overview = progress?.overview ?: return null
        if (overview.text.isCurated) return null
        val chunk = overview.suggestion.continueWith ?: return null
        val bookFinished = overview.chunksRead == overview.chunkCount
        return ContinueCard(
            textId = overview.text.id,
            segmentId = chunk.segment.id,
            title = overview.text.title,
            author = overview.text.authorOrNull(),
            chapter = chunk.segment.label,
            chunkNumber = chunk.position + 1,
            chunkCount = overview.chunkCount,
            place = progress.place?.toLabel()?.let { it.copy(finished = it.finished && bookFinished) },
            cover = overview.text.coverOf(covers),
            readSoFar = overview.readSoFar(),
        )
    }

    /**
     * La regla de la línea de progreso de la ficha y de la lista (G643), para que la tarjeta diga lo mismo que ellas
     * (criterio 2 de la fase 11): leído entero antes de los trozos; con trozos leídos detrás del marcador, cuántos
     * —`readPastSuggestion`, la regla que ellas leen de `:domain`—; y si no, null y el lugar del marcador.
     */
    private fun TextOverview.readSoFar(): ReadSoFar? = when {
        readWholeBeforeChunks && chunksRead == 0 -> ReadSoFar.BeforeChunks
        readPastSuggestion -> ReadSoFar.Chunks(read = chunksRead, of = chunkCount)
        else -> null
    }

    private fun LibraryEntry.toRecent(covers: Map<String, String>) = RecentText(
        textId = text.id,
        title = text.title,
        author = text.authorOrNull(),
        genre = text.genre,
        words = text.wordCount,
        difficulty = text.difficultyScore,
        cover = text.coverOf(covers),
    )

    /** El autor, o null si está en blanco: no se enseña. */
    private fun TextRecord.authorOrNull(): String? = author?.takeIf { it.isNotBlank() }

    /** La portada del inicio (G640): la real si ya se encontró y, para la generada, el autor corto de pie. */
    private fun TextRecord.coverOf(covers: Map<String, String>) = CoverUi(
        title = title,
        caption = authorOrNull()?.let(CoverArt::shortAuthor),
        imagePath = covers[contentHash],
    )
}

/**
 * La sesión abierta que se puede retomar, con lo que el inicio sabe de sus pasos.
 *
 * @property progress en una sesión con plan, por dónde va; null en una de un texto, o si el plan ya no
 *   se pudo leer (la sesión se cerró entre medias).
 */
data class OpenSession(
    val session: SessionRecord,
    val progress: PlanProgress? = null,
)

/**
 * Por dónde va una sesión con plan (`NextStep`): el primer paso pendiente, desde 0, y cuántos tiene el
 * plan. Los dos null si no queda ninguno pendiente y solo falta cerrarla: `NextStep` no dice entonces
 * cuántos eran, y la tarjeta no lo necesita.
 */
data class PlanProgress(
    val nextStepIndex: Int?,
    val stepCount: Int?,
)
