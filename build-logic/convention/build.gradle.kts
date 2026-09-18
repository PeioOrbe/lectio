plugins {
    `kotlin-dsl`
}

group = "app.lectio.buildlogic"

kotlin {
    jvmToolchain(libs.versions.jvmToolchain.get().toInt())
}

dependencies {
    // compileOnly: los convention plugins aplican estos plugins por su id, así que solo
    // necesitan verlos al compilar. En ejecución los aporta el build principal, que los
    // declara con `apply false` en su build.gradle.kts raíz.
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.ksp.gradlePlugin)
    compileOnly(libs.hilt.gradlePlugin)
    compileOnly(libs.room.gradlePlugin)
    compileOnly(libs.detekt.gradlePlugin)
    compileOnly(libs.ktlint.gradlePlugin)
    compileOnly(libs.kover.gradlePlugin)
    compileOnly(libs.roborazzi.gradlePlugin)
    compileOnly(libs.androidJunit5.gradlePlugin)
}
