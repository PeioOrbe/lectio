package app.lectio.feature.profile

import app.lectio.core.model.SessionRole
import app.lectio.domain.ChunkPosition
import app.lectio.domain.ProgramPlan
import app.lectio.domain.StartSuggestion
import app.lectio.domain.programAppliesLever

/**
 * Del plan del dominio a lo que pinta «Entrenar». Es una función pura: se prueba sin dominio ni
 * Compose, y el ViewModel solo le pasa lo que ya sabe.
 */
internal object TrainMapping {
    fun ready(
        plan: ProgramPlan.Ready,
        suggestion: StartSuggestion,
        fixationsPerLine: Int,
    ): TrainUiState.Ready = TrainUiState.Ready(
        level = plan.level,
        textId = plan.textId,
        title = plan.title,
        genre = plan.genre,
        segmentId = plan.segmentId,
        chunk = chunkLabel(plan.chunkPosition),
        wordCount = plan.wordCount,
        fixationsPerLine = fixationsPerLine,
        startWpm = suggestion.wpm,
        startFromAdaptive = suggestion.fromAdaptive,
        probe = suggestion.role == SessionRole.PROBE,
        groupsPending = !plan.level.programAppliesLever,
    )

    fun noText(plan: ProgramPlan.NoText): TrainUiState.NoText =
        TrainUiState.NoText(plan.level, plan.requirement, groupsPending = !plan.level.programAppliesLever)

    /**
     * La posición del trozo en valores de presentación: null en el texto entero y también si el
     * trozo no aparece entre los del texto, porque «trozo 0 de 5» no dice nada (como en el lector).
     */
    fun chunkLabel(position: ChunkPosition?): ChunkLabel? = position
        ?.takeIf { it.index >= 0 && it.total > 0 }
        ?.let { ChunkLabel(chapter = it.label, number = it.index + 1, of = it.total) }
}
