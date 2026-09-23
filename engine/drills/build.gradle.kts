// Motor de los ejercicios independientes del texto (docs/04 §8, docs/07 §4–§5): el ensayo en
// fotogramas y su comprobación exacta, la escalera al 80 %, los generadores de estímulos con semilla,
// la geometría del campo visual, los niveles y el guion del calentamiento.

plugins {
    id("lectio.jvm.engine")

    // DrillConfig se congela como JSON en `drill_result.configJson` (docs/fase-6-diseno.md §2.1).
    id("org.jetbrains.kotlin.plugin.serialization")
}

dependencies {
    // DrillType y SplitMix64Random. api: DrillType está en la firma pública de DrillConfig y del
    // resultado de una pasada, y quien la lee (:domain, :feature:drills) lo necesita.
    api(project(":core:model"))

    // PresentationScheduler, PresentationClock y TimingRecorder: un ensayo es una línea temporal
    // más, cuantizada por instantes como la del lector (docs/02 §2.3). api: TrialRun los expone.
    api(project(":engine:scheduling"))
}
