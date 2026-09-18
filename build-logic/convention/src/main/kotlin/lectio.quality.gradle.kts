import app.lectio.buildlogic.versionOf
import io.gitlab.arturbosch.detekt.Detekt

// Estilo y análisis estático en todos los módulos (docs/02 §6). Las reglas a medida —nada de
// `delay` ni `Thread.sleep` para temporizar, nada de `currentTimeMillis` para medir— están en
// config/detekt/detekt.yml; ktlint lee su estilo de .editorconfig.

plugins {
    id("io.gitlab.arturbosch.detekt")
    id("org.jlleitschuh.gradle.ktlint")
}

detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
}

tasks.withType<Detekt>().configureEach {
    jvmTarget = versionOf("jvmToolchain")
    reports {
        html.required.set(true)
        xml.required.set(false)
        txt.required.set(false)
        sarif.required.set(false)
        md.required.set(false)
    }
}
