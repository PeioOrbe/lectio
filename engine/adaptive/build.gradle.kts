// Controlador adaptativo de tres capas y curva psicométrica (docs/04 §6).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    // SessionConfigSnapshot: los umbrales de §6.3 se leen de la sesión que acaba de terminar, no de
    // los ajustes actuales, para que cada ajuste sea reproducible después. Y TextGenre, que es lo
    // que el nivel 6 cuenta.
    api(project(":core:model"))

    // corrected(raw, k): el objetivo se configura en bruta y la curva trabaja en corregida
    // (docs/10 §175a); la conversión es la misma función que usa la medida, no otra igual.
    implementation(project(":engine:metrics"))
}
