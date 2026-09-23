package app.lectio.feature.drills

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.domain.DrillProgress
import app.lectio.engine.drills.levels.DrillLevels

/** Del historial de cada ejercicio a la lista, sin estado: lo prueba `DrillsMappingTest`. */
internal object DrillsMapping {
    /** [histories] de cada tipo, en orden cronológico ([app.lectio.domain.DrillRepository.history]). */
    fun state(histories: Map<DrillType, List<DrillResultRecord>>): DrillsUiState.Ready {
        val items = DrillFamily.ORDER.map { item(it, histories[it].orEmpty()) }
        return DrillsUiState.Ready(
            field = items.filter { DrillFamily.of(it.type) != DrillFamily.PROCESSING },
            processing = items.filter { DrillFamily.of(it.type) == DrillFamily.PROCESSING },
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
