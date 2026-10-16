package app.lectio.trainer

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import org.junit.Test

/**
 * **Ningún código que va al APK llama a métodos de flujos de Java que Android solo tiene desde la API 33**, con
 * `minSdk` 26: `InputStream.readNBytes`, `readAllBytes`, `transferTo` (también el de `Reader`), `skipNBytes` y los
 * flujos nulos (`OutputStream.nullOutputStream`, `InputStream.nullInputStream` y los de `Reader` y `Writer`).
 *
 * El defecto que vigila (fase 12, capa B): el lector de las grabaciones de la fuerza (`Lfz1`, en `:domain`) usaba tres
 * de ellos. `:domain`, `:core:model` y los motores compilan contra el JDK, donde existen desde Java 9 u 11, y la única
 * comprobación de niveles de API de Android —lint, `NewApi`— ni mira esos módulos ni corre en el CI (solo en
 * `lintVitalRelease`, dentro de `instalar.sh`). El fallo saldría en un aparato con Android 12 o anterior, al leer una
 * grabación, y en ningún test.
 *
 * Es un test y no una regla de detekt por lo mismo que `DeviceModelOriginTest`: se prueba en negativo con fuentes de
 * mentira y corre en `testDebugUnitTest`, que el CI ya ejecuta.
 *
 * **Lo que no cubre**: busca nombres, no llamadas resueltas —un `readNBytes` de una clase propia con ese nombre
 * también cuenta, que es el error barato—; no mira las líneas de comentario; y no sabe de ninguna otra API de Java
 * posterior a la 26 de Android (`List.of` y compañía, de la 30, por ejemplo): esta lista es la de los flujos, que es
 * donde se cayó.
 */
class AndroidApiLevelTest {

    @Test
    fun ningunCodigoDelApkUsaLosMetodosDeFlujosDeLaApi33() {
        withClue("se leyeron fuentes de :domain: si no, la guarda pasaría en vacío") {
            apkSources.keys.any { it.startsWith("domain/src/main/") } shouldBe true
        }
        withClue("métodos de flujos que Android solo tiene desde la API 33, con minSdk 26") {
            uses(apkSources).shouldBeEmpty()
        }
    }

    /** Probado en negativo: el defecto, puesto otra vez donde estaba, y lo que no es una llamada. */
    @Test
    fun laGuardaCazaElDefectoYNoLoQueNoLlama() {
        val caught = listOf(
            "val prefix = input.readNBytes(8)",
            "val all = stream.readAllBytes()",
            "counting.transferTo(OutputStream.nullOutputStream())",
            "reader.transferTo(writer)",
            "input.skipNBytes(4)",
            "val none = InputStream.nullInputStream()",
            "val nowhere = Writer.nullWriter()",
        )
        val notCaught = listOf(
            "// antes se leía con input.readNBytes(8)",
            " * `transferTo` solo existe desde la API 33",
            "val bytes = file.readBytes()",
            "val read = input.read(buffer, 0, count)",
        )
        caught.forEach { line -> withClue(line) { uses(mapOf("x.kt" to line)).shouldNotBeEmpty() } }
        notCaught.forEach { line -> withClue(line) { uses(mapOf("x.kt" to line)).shouldBeEmpty() } }
    }

    private companion object {
        /** Las llamadas que se buscan: un punto o el nombre de la clase delante, y el paréntesis detrás. */
        val API_33_STREAM_CALLS = listOf(
            Regex("""\.readNBytes\s*\("""),
            Regex("""\.readAllBytes\s*\("""),
            Regex("""\.transferTo\s*\("""),
            Regex("""\.skipNBytes\s*\("""),
            Regex("""\bnull(OutputStream|InputStream|Reader|Writer)\s*\("""),
        )

        /** Cómo empieza una línea de comentario: el de línea, la apertura de un bloque o una línea de KDoc. */
        val COMMENT_STARTS = listOf("//", "/*", "*")

        /** Lo que va al APK: los módulos de la app. Fuera, `build-logic` y `tools/`, que corren en la JVM del PC. */
        val APK_MODULE_DIRS = listOf("app/", "core/", "domain/", "engine/", "data/", "feature/", "qgen/", "tracking/")

        val MAIN_SOURCE = Regex("""(^|/)src/main/""")

        fun uses(sources: Map<String, String>): List<String> = sources.flatMap { (path, text) ->
            text.lines().mapIndexedNotNull { index, line ->
                val code = line.trim()
                val isComment = COMMENT_STARTS.any { code.startsWith(it) }
                if (!isComment && API_33_STREAM_CALLS.any { it.containsMatchIn(code) }) {
                    "$path:${index + 1}: $code"
                } else {
                    null
                }
            }
        }

        /** El Kotlin y el Java de `src/main` de cada módulo del APK, por su ruta relativa a la raíz. */
        val apkSources: Map<String, String> by lazy {
            val root = repositoryRoot()
            root.walkTopDown()
                .onEnter { it == root || !(it.name.startsWith(".") || isGradleOutput(it)) }
                .filter { it.isFile && it.extension in setOf("kt", "java") }
                .map { it.relativeTo(root).invariantSeparatorsPath to it }
                .filter { (path, _) -> isApkSource(path) }
                .associate { (path, file) -> path to file.readText() }
        }

        fun isApkSource(path: String): Boolean =
            MAIN_SOURCE.containsMatchIn(path) && APK_MODULE_DIRS.any { path.startsWith(it) }

        /** El `build` de un proyecto de Gradle: el que está junto a su script. */
        fun isGradleOutput(dir: File): Boolean =
            dir.name == "build" && GRADLE_SCRIPTS.any { File(dir.parentFile, it).isFile }

        val GRADLE_SCRIPTS = listOf("build.gradle.kts", "settings.gradle.kts")

        fun repositoryRoot(): File {
            var dir = File("").absoluteFile
            while (!File(dir, "settings.gradle.kts").isFile) {
                dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
            }
            return dir
        }
    }
}
