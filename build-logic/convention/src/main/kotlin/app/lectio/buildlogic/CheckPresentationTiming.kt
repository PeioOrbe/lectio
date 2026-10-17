package app.lectio.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * CLAUDE.md, regla 4, y docs/02 §6, sin depender de la resolución de tipos de detekt: busca
 * en el código de producción las llamadas que no pueden temporizar ni medir la presentación.
 *
 * Es deliberadamente tosca —texto, no árbol sintáctico— y por eso se queda corta antes que
 * pasarse: ignora comentarios de línea y líneas de KDoc, y nada más.
 *
 * **Lo que no ve**, para no darlo por cubierto: una llamada escrita de otra forma (un alias de
 * importación, una referencia a función, una cadena construida), un reloj envuelto en una clase
 * propia, y cualquier fichero fuera de los módulos que la registran (el KDoc de
 * [registerPresentationTimingCheck] los enumera). Para lo que necesita resolución de tipos está
 * `ForbiddenMethodCall` de detekt, que solo se aplica al ejecutar `detektMain`.
 */
@CacheableTask
abstract class CheckPresentationTiming : DefaultTask() {

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    /** Marca vacía de tarea cumplida: sin salida, Gradle no podría darla por hecha. */
    @get:OutputFile
    abstract val marker: RegularFileProperty

    @TaskAction
    fun check() {
        // Un módulo que la registra y no aporta ni un fichero es la guarda pasando en silencio: el
        // código se movió de sourceSet o de paquete y nadie lo vigila. Sin @SkipWhenEmpty, la tarea
        // corre igual y falla aquí.
        if (sources.files.isEmpty()) {
            throw GradleException(
                "checkPresentationTiming no encontró ningún fichero que mirar en ${project.path}: " +
                    "¿el código de producción cambió de sitio?",
            )
        }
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
            // `import java.lang.Thread.sleep` y `sleep(16)`: lo mismo sin el nombre de la clase
            Regex("""\bsleep\s*\(""") to
                "dormir un hilo no temporiza la presentación, se llame como se llame (CLAUDE.md, regla 4)",
            Regex("""\bSystemClock\b""") to
                "SystemClock no es la base del tiempo de la presentación: System.nanoTime o el " +
                "frameTimeNanos del fotograma (CLAUDE.md, regla 4)",
            Regex("""\bpostDelayed\s*\(""") to
                "postDelayed produce «al menos N ms» como delay(): la línea temporal es absoluta " +
                "(docs/02 §2.3)",
            Regex("""\bTimer\s*\(""") to
                "un Timer tiene su propio hilo y su propia deriva: se presenta con withFrameNanos " +
                "(docs/02 §2.3)",
            Regex("""\bInstant\.now\s*\(""") to
                "el reloj de pared no mide la presentación, y el que hace falta se inyecta (Clock): " +
                "medir es System.nanoTime (CLAUDE.md, regla 4)",
        )
    }
}

/**
 * Registra [CheckPresentationTiming] como `checkPresentationTiming` sobre **todo** el código de
 * producción de este módulo (`src/main`, sea `kotlin/` o `java/`), y la cuelga de `check`. [what] dice
 * qué se vigila, para la descripción de la tarea.
 *
 * La registran los sitios que presentan o miden: cada `:engine:*` (`lectio.jvm.engine`), el lector, los
 * ejercicios, el cuestionario —que mide tiempos de respuesta— y el lector cómodo —que mide el tiempo activo
 * con `nanoTime`— (`lectio.android.feature`) y `:core:ui`,
 * donde vive el bucle de fotograma que comparten. **No** la registran `:feature:profile`, `:app` ni el
 * resto de pantallas: no presentan ni miden, y la guarda no dice nada de ellas.
 *
 * No hay patrón: mirar un paquete y no el módulo entero dejaba fuera lo que se moviera de sitio, y
 * mirar solo `src/main/kotlin` dejaba la tarea en NO-SOURCE, sin decirlo, en cuanto un módulo pusiera
 * sus fuentes en `src/main/java` (el sourceSet por defecto de AGP).
 */
fun Project.registerPresentationTimingCheck(what: String) {
    val check = tasks.register("checkPresentationTiming", CheckPresentationTiming::class.java) {
        group = "verification"
        description = "Prohíbe delay, sleep, currentTimeMillis y compañía en $what."
        sources.from(fileTree("src/main") { include("**/*.kt") })
        marker.set(layout.buildDirectory.file("checks/presentation-timing.ok"))
    }
    tasks.named("check") { dependsOn(check) }
}
