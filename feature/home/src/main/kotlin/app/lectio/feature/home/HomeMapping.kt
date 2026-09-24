package app.lectio.feature.home

import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.domain.LibraryEntry
import app.lectio.domain.TextOverview
import app.lectio.engine.adaptive.LevelDefinition

/**
 * De la biblioteca, la sesión abierta y el nivel vigente a lo que pinta el inicio (docs/07 §8). Es
 * una función pura: toda la lógica del inicio vive aquí y se prueba sin dominio ni Compose.
 */
internal object HomeMapping {
    /** Tres textos: el inicio no es la biblioteca (docs/07 §8). */
    const val RECENT_LIMIT = 3

    /**
     * @param resumable la sesión que se puede retomar, con su progreso si tiene plan ([OpenSession]).
     */
    fun state(
        entries: List<LibraryEntry>,
        overview: TextOverview?,
        resumable: OpenSession?,
        currentLevel: LevelDefinition? = null,
        recentLimit: Int = RECENT_LIMIT,
    ): HomeUiState = HomeUiState(
        loading = false,
        train = currentLevel?.let(::TrainCard),
        resume = resumeCard(resumable?.session?.takeIf { it.planKind == SessionPlanKind.READING }, entries),
        resumePlan = resumable?.let(::planResumeCard),
        continueReading = continueCard(overview),
        recent = entries.take(recentLimit).map { it.toRecent() },
    )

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
     * El texto de «Seguir leyendo»: el leído más recientemente que no esté terminado. Se elige por
     * [LibraryEntry.lastReadAt] y no por el orden de la lista, que también tiene en cuenta cuándo se
     * importó: un texto importado hoy y sin abrir no es «seguir leyendo».
     *
     * Se saltan los textos sin trozos: los de la fase 1 se guardaron sin trocear y su ficha no propone
     * ninguno, así que quedarse con uno de ellos —que es lo que hay el día del salto de fase— dejaría
     * al inicio sin tarjeta habiendo otros textos a medias.
     */
    fun continueCandidate(entries: List<LibraryEntry>): LibraryEntry? = entries
        .filter { it.lastReadAt != null && !it.finished && it.chunkCount > 0 }
        .maxByOrNull { requireNotNull(it.lastReadAt) }

    /** Una sesión sin texto (la calibración no deja ninguna, pero los ejercicios de la fase 4 sí) no se retoma. */
    private fun resumeCard(
        session: SessionRecord?,
        entries: List<LibraryEntry>,
    ): ResumeCard? {
        val textId = session?.textId ?: return null
        return ResumeCard(
            sessionId = session.id,
            textId = textId,
            title = entries.firstOrNull { it.text.id == textId }?.text?.title,
            wordsRead = session.wordsPresented,
        )
    }

    /** Sin trozo que proponer —el texto está terminado o no está troceado— no hay tarjeta. */
    private fun continueCard(overview: TextOverview?): ContinueCard? {
        val chunk = overview?.suggestion?.continueWith ?: return null
        return ContinueCard(
            textId = overview.text.id,
            segmentId = chunk.segment.id,
            title = overview.text.title,
            chapter = chunk.segment.label,
            chunkNumber = chunk.position + 1,
            chunkCount = overview.chunkCount,
        )
    }

    private fun LibraryEntry.toRecent() = RecentText(
        textId = text.id,
        title = text.title,
        author = text.author?.takeIf { it.isNotBlank() },
        genre = text.genre,
        words = text.wordCount,
        difficulty = text.difficultyScore,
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
