package app.lectio.buildlogic

import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

/**
 * Dentro de un convention plugin no existe el accesor `libs` de los scripts de módulo, así
 * que el catálogo se pide por su nombre. Todas las versiones del proyecto salen de aquí:
 * ningún convention plugin escribe un número a mano.
 */
internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun Project.versionOf(alias: String): String =
    libs.findVersion(alias).orElseThrow {
        IllegalStateException("El catálogo de versiones no define la versión «$alias»")
    }.requiredVersion

internal fun Project.intVersionOf(alias: String): Int = versionOf(alias).toInt()

internal fun Project.lib(alias: String): Provider<MinimalExternalModuleDependency> =
    libs.findLibrary(alias).orElseThrow {
        IllegalStateException("El catálogo de versiones no define la librería «$alias»")
    }
