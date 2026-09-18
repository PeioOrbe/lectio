package app.lectio.core.i18n

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lector de los `strings.xml` de **todos** los módulos, no solo de este.
 *
 * Recorre el repositorio en lugar de pedirle los recursos a Android porque la regla 5 de
 * `CLAUDE.md` habla de cualquier cadena de la app, y las pantallas viven en sus propios
 * módulos. El precio es que Gradle no ve esos ficheros como entradas de la tarea de test:
 * en local puede hacer falta `--rerun-tasks` tras cambiar cadenas de otro módulo; en el CI,
 * que siempre arranca limpio, no cambia nada.
 */
internal object StringResources {

    private val IGNORED_DIRECTORIES = setOf("build", ".git", ".gradle", ".idea", ".kotlin")

    /** Raíz del repositorio, subiendo desde el directorio del módulo. */
    private val repoRoot: File by lazy {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("No se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        dir
    }

    /** Todos los ficheros de cadenas de los módulos, en cualquier idioma. */
    fun files(): List<File> = repoRoot.walkTopDown()
        .onEnter { it.name !in IGNORED_DIRECTORIES }
        .filter { it.isFile && it.name == "strings.xml" }
        .toList()

    /** Clave → texto de un fichero concreto. */
    fun stringsIn(file: File): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            for (i in 0 until nodes.length) {
                val node = nodes.item(i)
                val key = node.attributes?.getNamedItem("name")?.nodeValue ?: continue
                put(key, node.textContent.orEmpty())
            }
        }
    }

    /** Módulo al que pertenece un fichero de cadenas, en forma relativa: `core/i18n`. */
    fun moduleOf(file: File): String = file.relativeTo(repoRoot).invariantSeparatorsPath.substringBefore("/src/")

    /**
     * Todas las cadenas de la app, con una clave que dice de dónde salen para que el fallo
     * señale el fichero: `core/i18n/values-en/nav_home`.
     */
    fun all(): Map<String, String> = files().flatMap { file ->
        stringsIn(file).map { (key, text) -> "${moduleOf(file)}/${file.parentFile?.name}/$key" to text }
    }.toMap()
}
