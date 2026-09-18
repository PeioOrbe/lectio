package app.lectio.domain

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TimingModeId
import app.lectio.engine.orp.OrpConfig
import app.lectio.engine.orp.OrpStrategyId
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

/** Si la sesión usa la estrategia A/B y necesita una semilla que sortear y guardar. */
fun usesAbStrategy(
    orpEnabled: Boolean,
    strategyId: String,
): Boolean = orpEnabled && strategyId == OrpStrategyId.AB
