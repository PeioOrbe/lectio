import app.lectio.buildlogic.versionOf
import io.gitlab.arturbosch.detekt.Detekt

import app.lectio.buildlogic.forbidProjectDependencies

// Estilo, análisis estático y reglas de dependencias en todos los módulos (docs/02 §6). Las reglas a
// medida —nada de `delay` ni `Thread.sleep` para temporizar, nada de `currentTimeMillis` para
// medir— están en config/detekt/detekt.yml; ktlint lee su estilo de .editorconfig.

plugins {
    id("io.gitlab.arturbosch.detekt")
    id("org.jlleitschuh.gradle.ktlint")
}

detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
}

// Las herramientas de tools/ son aplicaciones de consola: se ejecutan con una JavaExec, no se
// enlazan, y no viajan en el APK. Un módulo JVM se consume desde Android sin protestar, así que
// sin esta guarda sería el único tipo de dependencia prohibida del proyecto que compila en
// silencio. Vive aquí porque `lectio.quality` es el único plugin que aplican todos los módulos.
// Entre sí, las de tools/ sí pueden depender.
//
// Alcance: `withDependencies` corre al resolver una configuración, así que la guarda salta en las
// que el CI resuelve —compilación y ejecución de debug, y los tests unitarios— y no en las de
// androidTest, que el CI no resuelve. Se acepta: un módulo de `tools/` declarado solo para la suite
// instrumentada no viajaría en el APK, que es lo que esta regla protege.
if (!path.startsWith(":tools:")) {
    forbidProjectDependencies(
        prefixes = listOf(":tools"),
        reason = "las herramientas de tools/ no entran en el APK: se ejecutan con `validateCorpus` (docs/02 §3)",
    )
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
