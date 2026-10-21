// Motor de una sesión de fuerza (fase 12, docs/04 §9): cerrar una serie por la pausa, decidir el ejercicio de una
// serie, leer la carga de los discos, derivar los descansos, repartir las dudas, los totales —tonelaje, mejor
// serie, descanso medio, completas— y el 1RM estimado; y lo que queda de una sesión (G823): su registro, el panel
// de un periodo y si los colores de los discos se distinguen. Nada de Android ni de red: la tableta lo aplica sola
// sobre lo que el detector del PC le da (docs/09 G780).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    // Los registros y los enums de la fuerza (StrengthSetRecord, DiscSpec, StrengthDefinitions…). api: están en la
    // firma pública de las reglas, y quien las llama (:domain, :data:strength) los nombra.
    api(project(":core:model"))
}
