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

    // `.claude` lleva los worktrees de los agentes, que son copias del repositorio: sus cadenas
    // harían fallar (o pasar) este test por lo que hay en otra rama.
    private val IGNORED_DIRECTORIES = setOf("build", ".git", ".gradle", ".idea", ".kotlin", ".claude")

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

    /**
     * Los ficheros del corpus curado (docs/06 §2.2). Viajan dentro del APK y los lee el usuario,
     * así que la regla 5 de `CLAUDE.md` vale para ellos igual que para las cadenas de la interfaz.
     * No se analiza el JSON: se mira el fichero entero, que es texto en UTF-8 y lleva el cuerpo,
     * los enunciados y las opciones tal cual.
     */
    fun corpusFiles(): List<File> = File(repoRoot, "docs/corpus").walkTopDown()
        .onEnter { it.name !in IGNORED_DIRECTORIES }
        .filter { it.isFile && it.extension == "json" }
        .toList()

    /**
     * Clave → texto de un fichero concreto, con los `<string>` y **también las formas de cada
     * `<plurals>`**, cada una con la clave `nombre#quantity`. Los plurales llevan texto como
     * cualquier otra cadena: si se quedaran fuera, una frase prohibida (regla 5) o una forma sin
     * traducir pasarían el CI dentro de un `<item>`. La fase 2 estrenó los primeros plurales y
     * dejó ese hueco a la vista.
     */
    fun stringsIn(file: File): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        return buildMap {
            val strings = document.getElementsByTagName("string")
            for (i in 0 until strings.length) {
                val node = strings.item(i)
                val key = node.attributes?.getNamedItem("name")?.nodeValue ?: continue
                put(key, node.textContent.orEmpty())
            }
            val plurals = document.getElementsByTagName("plurals")
            for (i in 0 until plurals.length) {
                val plural = plurals.item(i)
                val name = plural.attributes?.getNamedItem("name")?.nodeValue ?: continue
                val items = plural.childNodes
                for (j in 0 until items.length) {
                    // Los hijos de un <plurals> son sus <item> y el texto en blanco entre ellos; en
                    // una condición y no en dos `continue`, que detekt no acepta en el mismo bucle.
                    val item = items.item(j)
                    val quantity = item.attributes?.getNamedItem("quantity")?.nodeValue
                    if (item.nodeName == "item" && quantity != null) {
                        put("$name#$quantity", item.textContent.orEmpty())
                    }
                }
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
