package app.lectio.feature.drills

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.domain.DrillProgress
import app.lectio.domain.LibraryEntry
import app.lectio.domain.TextOverview
import app.lectio.engine.drills.levels.DrillLevels

/** Del historial de cada ejercicio a la lista, sin estado: lo prueba `DrillsMappingTest`. */
internal object DrillsMapping {
    /**
     * [histories] de cada tipo, en orden cronológico ([app.lectio.domain.DrillRepository.history]), y el
     * trozo del texto continuo en dos columnas ([columnsText]).
     */
    fun state(
        histories: Map<DrillType, List<DrillResultRecord>>,
        columnsText: ColumnsText? = null,
    ): DrillsUiState.Ready {
        val items = DrillFamily.ORDER.map { item(it, histories[it].orEmpty()) }
        return DrillsUiState.Ready(
            field = items.filter { DrillFamily.of(it.type) != DrillFamily.PROCESSING },
            processing = items.filter { DrillFamily.of(it.type) == DrillFamily.PROCESSING },
            columnsText = columnsText,
        )
    }

    /**
     * El texto con el que se sigue leyendo: el leído más recientemente que no está terminado y tiene
     * trozos. Es la regla de «Seguir leyendo» del inicio (`HomeMapping.continueCandidate`, en
     * `:feature:home`, que un `:feature:*` no puede importar): las dos columnas leen el mismo trozo que el
     * inicio propone, y no uno elegido con otra regla.
     */
    fun continueCandidate(entries: List<LibraryEntry>): LibraryEntry? = entries
        .filter { it.lastReadAt != null && !it.finished && it.chunkCount > 0 }
        .maxByOrNull { requireNotNull(it.lastReadAt) }

    /** El trozo que la ficha de [overview] propone leer ahora ([app.lectio.domain.ReadingSuggestion]), o null. */
    fun columnsText(overview: TextOverview?): ColumnsText? {
        val chunk = overview?.suggestion?.continueWith ?: return null
        return ColumnsText(
            textId = overview.text.id,
            segmentId = chunk.segment.id,
            title = overview.text.title,
            chunkNumber = chunk.position + 1,
            chunkCount = overview.chunkCount,
        )
    }

    /**
     * El ejercicio [type] de la lista. Su último umbral es el de la última pasada **que cuenta** para la regla
     * de niveles: una con el periodo de fotograma equivocado o parada por marcados no midió lo pedido, y la
     * serie del resumen (`DrillProgress.series`) tampoco la enseña.
     */
    fun item(
        type: DrillType,
        history: List<DrillResultRecord>,
    ): DrillItem {
        val verdict = DrillProgress.verdict(type, history)
        val own = history.filter { it.drillType == type }
        val last = own.lastOrNull { DrillProgress.outcomeOf(it).counts }
        return DrillItem(
            type = type,
            levelName = DrillLevels.name(type, verdict.level),
            levelCount = DrillLevels.count(type),
            stalled = verdict.stalled,
            last = last?.let { record ->
                DrillProgress.thresholdOf(record)?.let { threshold ->
                    LastPass(
                        levelName = DrillLevels.name(type, record.level.coerceIn(1, DrillLevels.count(type))),
                        threshold = ThresholdView.of(type, threshold),
                    )
                }
            },
            hasPasses = own.isNotEmpty(),
        )
    }
}
