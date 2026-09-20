package app.lectio.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency

private val ANDROID_GROUPS = listOf("androidx.", "com.android", "com.google.android")

/**
 * Regla dura 1 de `CLAUDE.md`: los módulos de `engine` y `domain` no importan Android. El
 * tipo de plugin ya impide compilar `android.*`, pero no impide declarar una dependencia
 * de una biblioteca de AndroidX; esto sí.
 */
internal fun Project.forbidAndroidDependencies() {
    val modulePath = path
    configurations.configureEach {
        withDependencies {
            forEach { dependency ->
                val group = dependency.group.orEmpty()
                if (ANDROID_GROUPS.any { group.startsWith(it) }) {
                    throw GradleException(
                        "«$modulePath» es un módulo de Kotlin puro y no puede depender de Android " +
                            "(CLAUDE.md, regla 1). Dependencia declarada: $group:${dependency.name}. " +
                            "Si de verdad necesita Android, el código va en data/ o en feature/.",
                    )
                }
            }
        }
    }
}

/**
 * Regla de dependencias entre módulos verificada en el build (docs/02 §6). [prefixes] son
 * rutas de proyecto prohibidas, por ejemplo `:data` desde un motor.
 *
 * [allow] son rutas **exactas** que se salvan de un prefijo prohibido. Existe por un solo caso, el
 * de `:qgen:api`: docs/02 §3 pone ahí la interfaz `QuestionGenerator` y docs/06 §1 pone el
 * `QuestionResolver` en `:domain`, así que el resolutor tiene que poder nombrar el contrato. El
 * prefijo `:qgen` se escribió en la fase 0, antes de que existiera ningún módulo de qgen, y lo
 * que quiere prohibir es que la lógica conozca a los **generadores**; la excepción es exacta para
 * que `:qgen:local` o `:qgen:remote` sigan fuera.
 */
internal fun Project.forbidProjectDependencies(
    prefixes: List<String>,
    reason: String,
    allow: List<String> = emptyList(),
) {
    val modulePath = path
    configurations.configureEach {
        withDependencies {
            filterIsInstance<ProjectDependency>().forEach { dependency ->
                val forbidden = prefixes.any { dependency.path.startsWith(it) } && dependency.path !in allow
                // el classpath de los tests de un módulo lo incluye a él mismo: eso no es depender de otro
                if (dependency.path != modulePath && forbidden) {
                    throw GradleException("«$modulePath» no puede depender de «${dependency.path}»: $reason")
                }
            }
        }
    }
}
