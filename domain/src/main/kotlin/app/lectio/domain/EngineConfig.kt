package app.lectio.domain

import app.lectio.core.model.ChunkingDefaults
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TimingModeId
import app.lectio.engine.orp.OrpConfig
import app.lectio.engine.orp.OrpStrategyId
import app.lectio.engine.rsvp.ChunkTiming
import app.lectio.engine.rsvp.NaturalParams
import app.lectio.engine.rsvp.TimingMode

/*
 * Del snapshot congelado a la configuración de los motores. El lector presenta a partir del
 * snapshot, nunca de los ajustes en vivo: así lo que se guarda en la sesión es, por construcción,
 * lo que se presentó (docs/03 §2.3).
 */

fun SessionConfigSnapshot.naturalParams(): NaturalParams = NaturalParams(
    lengthWeight = lengthWeight,
    referenceChars = referenceChars,
    syllableWeight = syllableWeight,
    commaExtraMs = commaExtraMillis,
    semicolonExtraMs = semicolonExtraMillis,
    periodExtraMs = periodExtraMillis,
    paragraphExtraMs = paragraphExtraMillis,
    rareWordExtraMs = rareWordExtraMillis,
    numberExtraMs = numberExtraMillis,
    sentenceInitialFactor = sentenceInitialFactor,
    minMs = minWordMillis,
    maxFactor = maxWordFactor,
)

fun SessionConfigSnapshot.timingMode(): TimingMode = when (timingMode) {
    TimingModeId.CONSTANT -> TimingMode.Constant
    TimingModeId.NATURAL -> TimingMode.Natural(naturalParams())
}

/** Los campos opcionales del ORP (docs/03 §2.3) que lleguen nulos toman el valor por defecto del motor. */
fun SessionConfigSnapshot.orpConfig(): OrpConfig {
    val defaults = OrpConfig()
    return OrpConfig(
        enabled = orpEnabled,
        strategyId = orpStrategyId,
        proportion = orpProportion ?: defaults.proportion,
        customOffset = orpCustomOffset ?: defaults.customOffset,
        customMaxIndex = orpCustomMaxIndex ?: defaults.customMaxIndex,
        abStrategyA = orpAbStrategyA ?: defaults.abStrategyA,
        abStrategyB = orpAbStrategyB ?: defaults.abStrategyB,
        abSeed = orpAbSeed ?: defaults.abSeed,
    )
}

/**
 * Si la sesión agrupa palabras (modo 4, docs/04 §4). Con una palabra por fijación no hay grupos: es
 * el modo palabra a palabra, y la temporización de los grupos no se aplica aunque esté congelada.
 */
val SessionConfigSnapshot.groupsWords: Boolean get() = wordsPerFixation > 1

/**
 * Cómo se reparte el tiempo entre los grupos (docs/04 §4.3), o `null` si la sesión no agrupa. El
 * coste fijo es el congelado, no el de por defecto: si un día se estima de los datos (docs/10
 * §49d), las sesiones anteriores tienen que seguir midiéndose con el suyo.
 *
 * Un identificador que no se reconozca —el centinela `NONE` de antes de la fase 4 en una sesión que
 * de todas formas no agrupaba— no llega aquí: sin grupos se devuelve `null` antes de mirarlo, y con
 * grupos lo corrigió `UserPreferences.coherent()` antes de congelarlo.
 */
fun SessionConfigSnapshot.chunkTiming(): ChunkTiming? = if (groupsWords) groupTiming() else null

/**
 * Cómo se reparte el tiempo entre grupos, agrupe la sesión palabras o no. Lo necesita el modo 5
 * (docs/07 §2.3), donde las zonas de cada renglón son grupos aunque haya una palabra por fijación:
 * su temporización es la misma que la del modo 4, con el mismo coste fijo congelado.
 */
fun SessionConfigSnapshot.groupTiming(): ChunkTiming = when (chunkTimingId) {
    ChunkingDefaults.TIMING_PROPORTIONAL -> ChunkTiming.Proportional
    else -> ChunkTiming.FixedPlusLinear(chunkFixedCostMillis)
}

/** Si la sesión usa la estrategia A/B y necesita una semilla que sortear y guardar. */
fun usesAbStrategy(
    orpEnabled: Boolean,
    strategyId: String,
): Boolean = orpEnabled && strategyId == OrpStrategyId.AB
