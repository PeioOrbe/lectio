package app.lectio.core.i18n

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lector de los ficheros de cadenas de **todos** los módulos, no solo de este: `strings.xml` y también
 * `strings_<algo>.xml` de cada carpeta `values` o `values-<cualificadores>` (G624), que es como un módulo reparte
 * sus cadenas cuando son muchas —el lector cómodo, `strings_tools.xml`; las marcas, `strings_marks.xml`—. Android
 * los junta todos al compilar, así que para la regla 5 cuentan igual: un fichero que este lector no viera dejaría
 * sus frases fuera de `ForbiddenClaimsTest` y sus claves fuera de `TranslationsTest`.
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

    /** `strings.xml` o `strings_<algo>.xml`, con los caracteres que Android admite en un nombre de recurso. */
    private val STRING_FILE = Regex("strings(_[a-z0-9_]+)?\\.xml")

    /** `values` o `values-<cualificadores>`: `values-en`, `values-night`… */
    private val VALUES_DIRECTORY = Regex("values(-.+)?")

    /** Los dos idiomas que se exigen desde el primer día (docs/07 §10), por su carpeta. */
    private const val SPANISH = "values"
    private const val ENGLISH = "values-en"
    private val LANGUAGES = listOf(SPANISH, ENGLISH)

    /** Raíz del repositorio, subiendo desde el directorio del módulo. */
    private val repoRoot: File by lazy {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("No se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        dir
    }

    /**
     * Todos los ficheros de cadenas de los módulos, en cualquier idioma: los `strings*.xml` de una carpeta
     * `values*` (G624). [root] es el repositorio salvo en los tests de este mismo lector.
     */
    fun files(root: File = repoRoot): List<File> = root.walkTopDown()
        .onEnter { it.name !in IGNORED_DIRECTORIES }
        .filter { isStringFile(it) }
        .toList()

    /** Si [file] es un fichero de cadenas: `strings.xml` o `strings_<algo>.xml` dentro de un `values*`. */
    fun isStringFile(file: File): Boolean =
        file.isFile && STRING_FILE.matches(file.name) && VALUES_DIRECTORY.matches(file.parentFile?.name.orEmpty())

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
    fun moduleOf(
        file: File,
        root: File = repoRoot,
    ): String = file.relativeTo(root).invariantSeparatorsPath.substringBefore("/src/")

    /**
     * Todas las cadenas de la app, con una clave que dice de dónde salen para que el fallo señale el
     * fichero: `core/i18n/values-en/strings.xml/nav_home`. El nombre del fichero va en la clave porque un
     * módulo tiene varios (G624): sin él, dos cadenas con el mismo nombre en dos ficheros se pisarían en el
     * mapa y una de las dos no pasaría por la guarda.
     */
    fun all(root: File = repoRoot): Map<String, String> = files(root).flatMap { file ->
        val where = "${moduleOf(file, root)}/${file.parentFile?.name}/${file.name}"
        stringsIn(file).map { (key, text) -> "$where/$key" to text }
    }.toMap()

    /**
     * Lo que falta por traducir, un mensaje por hueco (docs/07 §10). Los ficheros se emparejan **por
     * módulo y por nombre** (G624): el `values/strings_tools.xml` de un módulo se compara con el
     * `values-en/strings_tools.xml` del mismo módulo, y no con todo lo que el módulo tenga en inglés, así
     * que una clave que solo está en el `strings.xml` del otro idioma también es un hueco. Un fichero sin su
     * pareja en el otro idioma es un hueco, en las dos direcciones. Los demás cualificadores (`values-night`…)
     * no entran: lo que se exige es el español y el inglés.
     */
    fun translationGaps(
        files: List<File>,
        root: File = repoRoot,
    ): List<String> = files
        .filter { it.parentFile?.name.orEmpty() in LANGUAGES }
        .groupBy { "${moduleOf(it, root)}/${it.name}" }
        .flatMap { (where, pair) -> gapsIn(where, pair) }

    /** Los huecos de un fichero de un módulo, con sus dos idiomas o con uno solo. */
    private fun gapsIn(
        where: String,
        pair: List<File>,
    ): List<String> {
        val byLanguage = LANGUAGES.associateWith { dir -> pair.firstOrNull { it.parentFile?.name == dir } }
        val missing = byLanguage.filterValues { it == null }.keys.map { "$where: falta $it/" }
        if (missing.isNotEmpty()) return missing
        val spanish = stringsIn(checkNotNull(byLanguage[SPANISH])).keys
        val english = stringsIn(checkNotNull(byLanguage[ENGLISH])).keys
        return listOfNotNull(
            (spanish - english).takeIf { it.isNotEmpty() }?.let { "$where, sin traducir al inglés: $it" },
            (english - spanish).takeIf { it.isNotEmpty() }?.let { "$where, sin traducir al español: $it" },
        )
    }
}
