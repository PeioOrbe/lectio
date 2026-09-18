// Build incluido con los convention plugins (docs/02 §3). Vive aparte del build principal
// porque sus plugins tienen que estar compilados antes de que se configure ningún módulo.

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        // El mismo catálogo que el build principal: una sola fuente de versiones.
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"

include(":convention")
