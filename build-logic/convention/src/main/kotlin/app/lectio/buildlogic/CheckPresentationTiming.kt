package app.lectio.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SkipWhenEmpty
import org.gradle.api.tasks.TaskAction

/**
 * CLAUDE.md, regla 4, y docs/02 §6, sin depender de la resolución de tipos de detekt: busca
 * en el código de producción las llamadas que no pueden temporizar ni medir la presentación.
 *
 * Es deliberadamente tosca —texto, no árbol sintáctico— y por eso se queda corta antes que
 * pasarse: ignora comentarios de línea y líneas de KDoc, y nada más.
 */
@CacheableTask
abstract class CheckPresentationTiming : DefaultTask() {

    @get:InputFiles
    @get:SkipWhenEmpty
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    /** Marca vacía de tarea cumplida: sin salida, Gradle no podría darla por hecha. */
    @get:OutputFile
    abstract val marker: RegularFileProperty

    @TaskAction
    fun check() {
        val violations = sources.files.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                val code = line.substringBefore("//").trim()
                if (code.startsWith("*") || code.startsWith("/*")) return@mapIndexedNotNull null
                FORBIDDEN_CALLS.firstOrNull { (pattern, _) -> pattern.containsMatchIn(code) }
                    ?.let { (_, reason) -> "${file.path}:${index + 1}: $reason\n    ${line.trim()}" }
            }
        }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "Llamadas prohibidas en código que temporiza o mide la presentación:\n" +
                    violations.joinToString("\n"),
            )
        }
        marker.get().asFile.writeText("")
    }

    private companion object {
        val FORBIDDEN_CALLS = listOf(
            Regex("""\bThread\.sleep\s*\(""") to
                "Thread.sleep() no sirve para temporizar la presentación (CLAUDE.md, regla 4)",
            Regex("""\bdelay\s*\(""") to
                "delay() produce «al menos N ms» con deriva acumulada; se usa la línea temporal " +
                "absoluta de PresentationScheduler (docs/02 §2.3)",
            Regex("""\bcurrentTimeMillis\s*\(""") to
                "se mide con System.nanoTime o con el frameTimeNanos del fotograma, nunca con " +
                "currentTimeMillis (CLAUDE.md, regla 4)",
        )
    }
}
