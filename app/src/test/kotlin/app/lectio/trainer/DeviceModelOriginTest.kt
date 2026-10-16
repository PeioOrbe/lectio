package app.lectio.trainer

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import org.junit.Test

/**
 * **El móvil se nombra de una sola forma** (docs/03 §2.3, docs/10 §25d): ningún código de producción lee
 * `Build.MODEL` fuera de una llamada a `DeviceModel.of` (`:core:model`), que lo escribe «fabricante modelo».
 *
 * El defecto que vigila: la sesión guardaba `"${Build.MANUFACTURER} ${Build.MODEL}"` y el importador
 * recibía `Build.MODEL` a secas, la restauración comparaba las dos cadenas y restaurar en el mismo móvil
 * avisaba **siempre** de otro dispositivo, con una marca de discontinuidad falsa que nada borra. Los tests
 * no lo veían porque usaban el mismo literal en los dos lados. Cualquier sitio nuevo que lea el modelo a
 * mano reabre el defecto sin que falle nada más.
 *
 * Es un test y no una tarea de Gradle por lo mismo que `NetworkPermissionOriginTest`: se prueba en
 * negativo con fuentes de mentira y corre en `testDebugUnitTest`, que el CI ya ejecuta.
 *
 * **Lo que no cubre**, dicho para que nadie lo dé por cubierto:
 *  - **Busca el nombre, no la llamada.** Una llamada a `DeviceModel.of` con paréntesis dentro de sus
 *    argumentos no se reconoce y su `Build.MODEL` cuenta como suelto: es el error barato, el que falla.
 *  - **No mira las líneas de comentario** —las de `//`, la que abre un bloque de comentario y las que
 *    empiezan por `*`—: nombrar `Build.MODEL` en un KDoc no guarda nada, y varios lo hacen para explicar de
 *    dónde sale el valor. (Aquí no se escribe la apertura de bloque literal: dentro de un KDoc abriría un
 *    comentario anidado, que Kotlin admite, y el KDoc no se cerraría nunca.)
 *  - **No mira `Build.MANUFACTURER` suelto**, que por sí solo no describe ningún móvil.
 */
class DeviceModelOriginTest {

    @Test
    fun ningunCodigoDeProduccionLeeBuildModelFueraDeDeviceModelOf() {
        withClue("se leyeron fuentes de producción de :app: si no, la guarda pasaría en vacío") {
            productionSources.keys.any { it.startsWith("app/src/main/") } shouldBe true
        }
        withClue("código de producción que lee Build.MODEL sin pasar por DeviceModel.of (docs/10 §25d)") {
            looseReads(productionSources).shouldBeEmpty()
        }
    }

    /**
     * **La guarda ve las llamadas de verdad**: el modelo se lee en dos sitios, lo que guarda cada sesión
     * (`deviceContext`) y con lo que el importador nombra este móvil, y los dos pasan por `DeviceModel.of`.
     * Si alguien los reescribe con otros nombres, esto falla y avisa de que la guarda se ha quedado vieja.
     */
    @Test
    fun laGuardaVeLasDosLlamadasDeVerdad() {
        val calls = productionSources.values.sumOf { text -> DEVICE_MODEL_CALL.findAll(codeOf(text)).count() }
        withClue("deviceContext y el importador nombran el móvil con DeviceModel.of") {
            calls shouldBeGreaterThanOrEqual 2
        }
        listOf(PRESENTATION_WINDOW, SESSIONS_MODULE).forEach { path ->
            withClue("$path se leyó y llama a DeviceModel.of") {
                DEVICE_MODEL_CALL.containsMatchIn(codeOf(productionSources.getValue(path))) shouldBe true
            }
        }
    }

    /** Probado en negativo: las dos formas del defecto, puestas otra vez donde estaban. */
    @Test
    fun laGuardaCazaElDefectoDondeEstaba() {
        val bareModel = "    ): DataImporter = RoomDataImporter(lectio, timing, bodies, Build.MODEL)\n"
        val importer = productionSources + mapOf(SESSIONS_MODULE to bareModel)
        withClue("el importador con Build.MODEL a secas tiene que fallar: si no, la guarda no mira") {
            looseReads(importer).single() shouldContain "$SESSIONS_MODULE:1"
        }

        val template = "import android.os.Build\n\n        deviceModel = \"\${Build.MANUFACTURER} \${Build.MODEL}\",\n"
        val session = productionSources + mapOf(PRESENTATION_WINDOW to template)
        withClue("la sesión con la plantilla a mano tiene que fallar, aunque escriba el mismo formato") {
            looseReads(session).single() shouldContain "$PRESENTATION_WINDOW:3"
        }
    }

    /** Fila a fila: qué cuenta como leer el modelo suelto y qué no. */
    @Test
    fun laGuardaDistingueLoSueltoDeLoQuePasaPorDeviceModelOf() {
        val loose = listOf(
            "val model = Build.MODEL",
            "val model = android.os.Build.MODEL",
            "import android.os.Build.MODEL",
            "RoomDataImporter(lectio, timing, bodies, Build.MODEL)",
            "deviceModel = \"\${Build.MANUFACTURER} \${Build.MODEL}\",",
            // Dentro de la llamada vale; al lado, en la misma línea, no.
            "val x = DeviceModel.of(Build.MANUFACTURER, Build.MODEL) + Build.MODEL",
        )
        val allowed = listOf(
            "deviceModel = DeviceModel.of(Build.MANUFACTURER, Build.MODEL),",
            "RoomDataImporter(lectio, timing, bodies, DeviceModel.of(Build.MANUFACTURER, Build.MODEL))",
            "// antes se pasaba Build.MODEL a secas",
            " * El modelo de este móvil (`Build.MODEL`) en el momento de restaurar",
            "/* Build.MODEL */",
            "val maker = Build.MANUFACTURER",
        )

        loose.forEach { line -> withClue(line) { looseReads(mapOf("x.kt" to line)).shouldNotBeEmpty() } }
        allowed.forEach { line -> withClue(line) { looseReads(mapOf("x.kt" to line)).shouldBeEmpty() } }
    }

    /** Una llamada partida en varias líneas, como la deja ktlint cuando no cabe, también vale. */
    @Test
    fun unaLlamadaEnVariasLineasTambienVale() {
        val multiline = """
            |val name = DeviceModel.of(
            |    Build.MANUFACTURER,
            |    Build.MODEL,
            |)
            |val loose = Build.MODEL
        """.trimMargin()

        looseReads(mapOf("x.kt" to multiline)).also {
            it shouldHaveSize 1
            it.single() shouldContain "x.kt:5"
        }
    }

    private companion object {
        const val PRESENTATION_WINDOW = "core/ui/src/main/kotlin/app/lectio/core/ui/presentation/PresentationWindow.kt"
        const val SESSIONS_MODULE = "data/sessions/src/main/kotlin/app/lectio/data/sessions/di/SessionsModule.kt"

        /** Leer el modelo: `Build.MODEL`, también con el paquete delante o en un import estático. */
        val BUILD_MODEL = Regex("""\bBuild\.MODEL\b""")

        /** Una llamada a `DeviceModel.of` sin paréntesis dentro; `[^()]` cruza saltos de línea. */
        val DEVICE_MODEL_CALL = Regex("""\bDeviceModel\.of\([^()]*\)""")

        /** Cómo empieza una línea de comentario: el de línea, la apertura de un bloque o una línea de KDoc. */
        val COMMENT_STARTS = listOf("//", "/*", "*")

        /** [text] con las líneas de comentario vaciadas, para que los números de línea sigan valiendo. */
        fun codeOf(text: String): String = text.lines().joinToString("\n") { line ->
            if (COMMENT_STARTS.any { line.trim().startsWith(it) }) "" else line
        }

        /**
         * Cada lectura de `Build.MODEL` fuera de una llamada a `DeviceModel.of`, como `ruta:línea: texto`.
         * Las llamadas se tapan con espacios —conservando los saltos de línea— y se busca lo que queda.
         */
        fun looseReads(sources: Map<String, String>): List<String> = sources.flatMap { (path, text) ->
            val masked = DEVICE_MODEL_CALL.replace(codeOf(text)) { call -> call.value.replace(NOT_NEWLINE, " ") }
            masked.lines().mapIndexedNotNull { index, line ->
                if (BUILD_MODEL.containsMatchIn(line)) "$path:${index + 1}: ${text.lines()[index].trim()}" else null
            }
        }

        val NOT_NEWLINE = Regex("""[^\n]""")

        /**
         * Todo el código de producción del repositorio (`src/main`, Kotlin y Java), por su ruta relativa a la
         * raíz. No entra en los directorios de salida de Gradle ni en los ocultos: en `.claude/worktrees` hay
         * copias enteras del árbol, como dice `NetworkPermissionOriginTest`.
         */
        val productionSources: Map<String, String> by lazy {
            val root = repositoryRoot()
            root.walkTopDown()
                .onEnter { it == root || !isSkipped(it) }
                .filter { it.isFile && it.extension in SOURCE_EXTENSIONS }
                .map { it.relativeTo(root).invariantSeparatorsPath to it }
                .filter { (path, _) -> MAIN_SOURCE.containsMatchIn(path) }
                .associate { (path, file) -> path to file.readText() }
        }

        val SOURCE_EXTENSIONS = setOf("kt", "java")
        val MAIN_SOURCE = Regex("""(^|/)src/main/""")

        /** Un directorio oculto, o el `build` de un proyecto de Gradle: el que está junto a su script. */
        fun isSkipped(dir: File): Boolean {
            val isGradleOutput = dir.name == "build" && GRADLE_SCRIPTS.any { File(dir.parentFile, it).isFile }
            return dir.name.startsWith(".") || isGradleOutput
        }

        val GRADLE_SCRIPTS = listOf("build.gradle.kts", "settings.gradle.kts")

        /** La raíz del repositorio, subiendo hasta `settings.gradle.kts` como `OptionalPortsTest`. */
        fun repositoryRoot(): File {
            var dir = File("").absoluteFile
            while (!File(dir, "settings.gradle.kts").isFile) {
                dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
            }
            return dir
        }
    }
}
