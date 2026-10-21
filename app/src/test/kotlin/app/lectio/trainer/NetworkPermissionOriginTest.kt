package app.lectio.trainer

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import org.junit.Test

/**
 * **La regla 7, con guarda automática** (CLAUDE.md): el permiso `INTERNET` y el texto en claro
 * (`android:usesCleartextTraffic`) llegan al manifiesto fusionado de la app **solo** desde `:qgen:remote`,
 * y ningún código de producción fuera de ese módulo abre una conexión.
 *
 * Hasta la fase 9 se comprobaba a mano, porque lo único que había que ver era que el permiso **no estaba**.
 * Con `:qgen:remote` en el grafo el permiso está de verdad, y lo que hay que vigilar pasa a ser **de dónde
 * viene**: cualquier dependencia nueva —un SDK, una biblioteca de red— puede traerlo en su manifiesto sin
 * tocar ningún fichero del proyecto, y el fusionado lo uniría al de `:qgen:remote` sin quejarse. Mirar el
 * APK ya no basta, porque el APK lo tiene igual en los dos casos.
 *
 * Por eso lee el **informe** del fusionado (`manifest-merger-<variante>-report.txt`) y no el manifiesto
 * fusionado: el manifiesto dice qué hay, y solo el informe dice quién lo trajo. Su ruta llega por la
 * propiedad [REPORT_PROPERTY], que pone `app/build.gradle.kts` junto con la dependencia de la tarea que
 * lo escribe. **Sin la propiedad o sin el fichero, falla**: una guarda que no encuentra lo que mira no
 * puede pasar en vacío.
 *
 * Es un test y no una tarea de Gradle por lo mismo que `ForbiddenClaimsTest` y `OptionalPortsTest`: así
 * se prueba en negativo, con informes y fuentes de mentira, y corre en `testDebugUnitTest`, que el CI ya
 * ejecuta.
 *
 * **Lo que no cubre**, dicho para que nadie lo dé por cubierto:
 *  - **A qué host se conecta** `:qgen:remote`. El texto en claro, una vez en el fusionado, vale para toda la
 *    app; que una dirección `http` sea de la red local lo decide `RemoteEndpoint` antes de cada conexión,
 *    y eso no se ve en ningún manifiesto.
 *  - **La guarda de fuentes busca nombres, no llamadas.** Caza las formas de abrir una conexión con la
 *    biblioteca estándar, las tres bibliotecas de red más probables y Jsoup, escritas con su nombre; un
 *    cliente de red nuevo, con otros nombres, lo tiene que ver quien revise la dependencia. Tampoco mira las
 *    líneas de comentario: nombrar `HttpURLConnection` en un KDoc no abre nada.
 *  - **Jsoup se usa en `:data:ingest-epub` para analizar el XHTML de los libros** (fase 11, G600), y Jsoup
 *    sabe abrir conexiones. Lo que la guarda deja pasar es `Jsoup.parse` de una cadena o de un flujo que ya
 *    está en memoria; lo que caza es `Jsoup.connect` y `Jsoup.newSession` —también como referencia,
 *    `Jsoup::connect`—, sus clases de conexión, `Jsoup.parse` con una URL, las dos conexiones que da un
 *    documento ya analizado —`Document.connection()` y los formularios (`forms()`, `expectForm`,
 *    `FormElement`), cuyo `submit()` devuelve una conexión lista— y los alias que esconden el nombre
 *    (`import org.jsoup.Jsoup as J`, un `typealias` de `Jsoup`) (revisión de la capa B, B14). Un
 *    `Jsoup.parse(direccion, PLAZO)` con el plazo en una constante no lo ve: sin tipos, no se distingue de
 *    `Jsoup.parse(html, BASE)`. Tampoco un `forms()` llamado sin receptor dentro de un `with(documento)`: ese
 *    patrón necesita el punto delante para no confundirse con una función del proyecto que se llama igual
 *    (`connection()` sí se caza sin punto).
 */
class NetworkPermissionOriginTest {

    @Test
    fun elPermisoInternetSoloLoTraeQgenRemote() {
        withClue("de dónde llega INTERNET al fusionado; solo puede ser $REMOTE_MODULE") {
            elementOrigins(realReport, INTERNET) shouldBe setOf(REMOTE_MODULE)
        }
    }

    @Test
    fun usesCleartextTrafficSoloLoTraeQgenRemote() {
        withClue("de dónde llega android:usesCleartextTraffic al fusionado; solo puede ser $REMOTE_MODULE") {
            attributeOrigins(realReport, APPLICATION, CLEARTEXT) shouldBe setOf(REMOTE_MODULE)
        }
    }

    /**
     * **El analizador lee el informe como lo escribe AGP**, comprobado sobre el de verdad y con algo que no
     * es de la regla 7: `POST_NOTIFICATIONS` lo declara el manifiesto de la propia app, cuya línea de origen
     * no lleva corchetes. Si el formato cambiara, las dos guardas de arriba podrían fallar por el motivo
     * equivocado o, peor, dejar de ver un origen; esto lo diría antes.
     */
    @Test
    fun elAnalizadorLeeElInformeDeVerdad() {
        withClue("POST_NOTIFICATIONS lo declara app/src/main/AndroidManifest.xml") {
            elementOrigins(realReport, "uses-permission#android.permission.POST_NOTIFICATIONS")
                .shouldNotBeNull()
                .shouldContain(APP_MODULE)
        }
    }

    /** Un permiso que llega también desde la app o desde una biblioteca: una violación cada uno. */
    @Test
    fun laGuardaCazaUnInternetDeOtroSitio() {
        val fromApp = report(
            INTERNET,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:20:5-67",
            "MERGED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            "\tandroid:name",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:20:22-64",
        )
        val fromLibrary = report(
            INTERNET,
            "ADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            "MERGED from [com.squareup.okhttp3:okhttp:4.12.0] C:\\gradle\\okhttp-4.12.0\\AndroidManifest.xml:3:5-67",
            "\tandroid:name",
            "\t\tADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:22-64",
        )

        violations(INTERNET, elementOrigins(fromApp, INTERNET)).also {
            it shouldHaveSize 1
            it.single() shouldContain APP_MODULE
        }
        violations(INTERNET, elementOrigins(fromLibrary, INTERNET)).also {
            it shouldHaveSize 1
            it.single() shouldContain "com.squareup.okhttp3:okhttp:4.12.0"
        }
    }

    /**
     * Lo que va **después** del bloque del permiso no es suyo: el siguiente elemento empieza en la columna 0
     * sin «from». Sin ese corte, el permiso de WorkManager que sigue al de INTERNET contaría como origen de
     * INTERNET y la guarda fallaría con una biblioteca que no lo trae; o, al revés, no vería el final.
     */
    @Test
    fun elBloqueDeUnPermisoAcabaEnElSiguienteElemento() {
        val lines = report(
            INTERNET,
            "ADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            "\tandroid:name",
            "\t\tADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:22-64",
            "uses-permission#android.permission.WAKE_LOCK",
            "ADDED from [androidx.work:work-runtime:2.12.0] C:\\gradle\\work-runtime\\AndroidManifest.xml:23:5-68",
        )

        elementOrigins(lines, INTERNET) shouldBe setOf(REMOTE_MODULE)
    }

    /** El texto en claro, igual: puesto también por la app, es una violación. */
    @Test
    fun laGuardaCazaUnTextoEnClaroDeOtroSitio() {
        val lines = report(
            APPLICATION,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:51:5-141:19",
            "MERGED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:22:5-58",
            "\tandroid:label",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:56:9-41",
            "\t$CLEARTEXT",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:57:9-44",
            "\t\tMERGED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:22:18-55",
            "\tandroid:theme",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:58:9-44",
            "activity#app.lectio.trainer.MainActivity",
        )

        attributeOrigins(lines, APPLICATION, CLEARTEXT) shouldBe setOf(APP_MODULE, REMOTE_MODULE)
        violations(CLEARTEXT, attributeOrigins(lines, APPLICATION, CLEARTEXT)) shouldHaveSize 1
    }

    /**
     * Que **falte** también es una violación: querría decir que `:qgen:remote` se salió del grafo de `:app`,
     * y entonces la función del modelo del PC no podría enviar nada aunque Ajustes dijera que sí.
     */
    @Test
    fun laGuardaCazaQueFalteElPermiso() {
        val lines = report(
            "uses-permission#android.permission.POST_NOTIFICATIONS",
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:49:5-77",
            APPLICATION,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:51:5-141:19",
            "\tandroid:label",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:56:9-41",
        )

        violations(INTERNET, elementOrigins(lines, INTERNET)).shouldNotBeEmpty()
        violations(CLEARTEXT, attributeOrigins(lines, APPLICATION, CLEARTEXT)).shouldNotBeEmpty()
    }

    @Test
    fun ningunCodigoDeProduccionFueraDeQgenRemoteAbreConexiones() {
        withClue("se leyeron fuentes de producción de :app: si no, la guarda pasaría en vacío") {
            productionSources.keys.any { it.startsWith("app/src/main/") } shouldBe true
        }
        withClue("código de producción fuera de $REMOTE_DIR que abre conexiones (regla 7)") {
            connectionUses(productionSources).shouldBeEmpty()
        }

        // Probado en negativo: la misma línea que usa el transporte de :qgen:remote, puesta en :domain.
        val mutated = productionSources +
            ("domain/src/main/kotlin/app/lectio/domain/Leak.kt" to "import java.net.HttpURLConnection\n")
        withClue("con una conexión en :domain la guarda tiene que fallar: si no, no mira") {
            connectionUses(mutated).single() shouldContain "domain/src/main/kotlin/app/lectio/domain/Leak.kt:1"
        }
    }

    /**
     * **Los patrones cazan el código de verdad**: el transporte de `:qgen:remote` abre sus conexiones con
     * ellos, así que mirado sin excluirlo tiene que salir. Si alguien reescribe ese transporte con otros
     * nombres, esto falla y avisa de que la lista de [CONNECTION_APIS] se ha quedado vieja.
     */
    @Test
    fun losPatronesCazanElTransporteDeQgenRemote() {
        val remote = productionSources.filterKeys { it.startsWith(REMOTE_DIR) }
        withClue("se leyeron las fuentes de $REMOTE_DIR") { remote.keys.shouldNotBeEmpty() }
        withClue("el transporte de $REMOTE_DIR abre conexiones y los patrones no lo ven") {
            remote.flatMap { (path, text) -> usesIn(path, text) }.shouldNotBeEmpty()
        }
    }

    /** Fila a fila: qué cuenta como abrir una conexión y qué no, con `java.net.URLEncoder` a la cabeza. */
    @Test
    fun laGuardaDeFuentesDistingueLoQueAbreDeLoQueNo() {
        val opens = listOf(
            "import java.net.HttpURLConnection",
            "import javax.net.ssl.HttpsURLConnection",
            "import java.net.URLConnection",
            "import java.net.URL",
            "val url = java.net.URL(address)",
            "val connection = url.openConnection()",
            "import java.net.Socket",
            "import java.net.ServerSocket",
            "import java.net.*",
            "import okhttp3.OkHttpClient",
            "import retrofit2.Retrofit",
            "import io.ktor.client.HttpClient",
            // Jsoup (fase 11, G600): todo lo que abre una conexión, también sin importar java.net
            "val page = Jsoup.connect(address).get()",
            "val page = Jsoup .connect (address).get()",
            "val session = Jsoup.newSession()",
            "import org.jsoup.Jsoup.connect",
            "import org.jsoup.Connection",
            "import org.jsoup.helper.HttpConnection",
            "import org.jsoup.*",
            "val doc = Jsoup.parse(URL(address), 5000)",
            "val doc = Jsoup.parse(java.net.URL(address), 5000)",
            "val doc = Jsoup.parse(url, timeoutMillis)",
            "val doc = Jsoup.parse(uri.toURL(), 3_000)",
        )
        val doesNotOpen = listOf(
            // El caso por el que la guarda usa `java\.net\.URL\b` y no `java.net.URL` a secas.
            "import java.net.URLEncoder",
            "import java.net.URLDecoder",
            "import java.net.URI",
            "import java.net.SocketTimeoutException",
            "// el transporte usa HttpURLConnection",
            " * con `java.net.URL` en un KDoc",
            "/* openConnection() */",
            // Jsoup analizando lo que ya está en memoria, que es lo único que hace :data:ingest-epub
            "val doc = Jsoup.parse(html, baseUri)",
            "val doc = Jsoup.parse(html, \"\")",
            "fun parse(bytes: ByteArray): Document = Jsoup.parse(ByteArrayInputStream(bytes), null, \"\")",
            "val doc = Jsoup.parse(html)",
            "import org.jsoup.Jsoup",
            "import org.jsoup.nodes.Document",
            "import org.jsoup.select.NodeTraversor",
            " * nunca Jsoup.connect: solo Jsoup.parse",
        )

        opens.forEach { line -> withClue(line) { usesIn("x.kt", line).shouldNotBeEmpty() } }
        doesNotOpen.forEach { line -> withClue(line) { usesIn("x.kt", line).shouldBeEmpty() } }
    }

    /**
     * Fila a fila, lo de Jsoup que no lleva su nombre delante (revisión de la capa B, B14): las conexiones que da
     * un documento ya analizado —el que devuelve `Jsoup.parse`, sin importar nada de red— y el nombre escondido
     * detrás de una referencia o de un alias. Y lo que se le parece sin serlo, tal como está hoy en el proyecto.
     */
    @Test
    fun laGuardaCazaLoQueAbreUnDocumentoDeJsoupYLosAlias() {
        val opens = listOf(
            // lo que un documento ya analizado abre sin importar nada de red
            "val page = Html.parse(bytes).connection().url(href).get()",
            "val page = doc.connection ( ).get()",
            "with(doc) { connection().get() }",
            "doc.select(\"form\").forms().first().submit().execute()",
            "val forms = doc.forms()",
            "val response = doc.expectForm(\"form\").submit().execute()",
            "val form = element as FormElement",
            "import org.jsoup.nodes.FormElement",
            // el nombre escondido detrás de una referencia o de un alias
            "val open = Jsoup::connect",
            "val open = org.jsoup.Jsoup :: newSession",
            "import org.jsoup.Jsoup as J",
            "import org.jsoup.Jsoup.connect as open",
            "import org.jsoup.Connection as C",
            "private typealias J = org.jsoup.Jsoup",
        )
        val doesNotOpen = listOf(
            "private val pool: WordPool by lazy { WordPool(ID, select(forms())) }",
            "fun forms(limit: Int = RankedLexicon.DEFAULT_RARE_ABOVE): List<String> {",
            "p.submit(s.trial, t, given, millis)",
            "keyboardActions = KeyboardActions(onDone = { submit() }),",
            "val text = doc.body().wholeText()",
            "val connections = countConnections(graph)",
        )

        opens.forEach { line -> withClue(line) { usesIn("x.kt", line).shouldNotBeEmpty() } }
        doesNotOpen.forEach { line -> withClue(line) { usesIn("x.kt", line).shouldBeEmpty() } }
    }

    /**
     * Qué está mal en [origins] para algo que solo puede traer [REMOTE_MODULE]: que no esté (`null` o sin
     * ningún origen), o cada origen que no sea él.
     */
    private fun violations(
        what: String,
        origins: Set<String>?,
    ): List<String> = if (origins.isNullOrEmpty()) {
        listOf("$what no está en el fusionado: $REMOTE_MODULE se ha salido del grafo de :app")
    } else {
        (origins - REMOTE_MODULE).map { "$what llega también desde $it" }
    }

    /**
     * Los orígenes del elemento [key] (`uses-permission#…`), o `null` si el informe no lo tiene. En el
     * informe, la clave de cada elemento va en la columna 0 y sus orígenes debajo, también en la columna 0
     * y empezando por «ADDED from», «MERGED from» o «INJECTED from»; los atributos van después, sangrados
     * con un tabulador, y los orígenes de cada atributo con dos. El bloque acaba en la siguiente línea de la
     * columna 0 que no es un origen: la clave del elemento siguiente.
     */
    private fun elementOrigins(
        report: List<String>,
        key: String,
    ): Set<String>? = blockOf(report, key)
        ?.filterNot { it.startsWith("\t") }
        ?.mapNotNull(::originOf)
        ?.toSet()

    /** Los orígenes del atributo [attribute] del elemento [key], o `null` si falta el uno o el otro. */
    private fun attributeOrigins(
        report: List<String>,
        key: String,
        attribute: String,
    ): Set<String>? {
        val block = blockOf(report, key).orEmpty()
        val at = block.indexOf("\t$attribute")
        return if (at < 0) {
            null
        } else {
            block.drop(at + 1)
                .takeWhile { it.startsWith("\t\t") }
                .mapNotNull { originOf(it.trimStart('\t')) }
                .toSet()
        }
    }

    /** Las líneas que siguen a la clave [key] hasta la del elemento siguiente, o `null` si no está. */
    private fun blockOf(
        report: List<String>,
        key: String,
    ): List<String>? {
        val start = report.indexOf(key)
        return if (start < 0) {
            null
        } else {
            report.drop(start + 1).takeWhile { it.startsWith("\t") || originOf(it) != null }
        }
    }

    /**
     * El módulo o la biblioteca de una línea de origen: lo que va entre corchetes, que es como el informe
     * nombra un módulo del proyecto (`[:qgen:remote]`) o una biblioteca (`[androidx.work:work-runtime:…]`).
     * Sin corchetes, el origen es el manifiesto de la propia app, que el informe nombra por su ruta.
     */
    private fun originOf(line: String): String? = ORIGIN_PREFIXES
        .firstOrNull { line.startsWith(it) }
        ?.let { prefix -> line.removePrefix(prefix) }
        ?.let { source ->
            if (source.startsWith("[")) source.substringAfter("[").substringBefore("]") else APP_MODULE
        }

    /**
     * Cada línea de [text] que usa una de [CONNECTION_APIS], como `ruta:línea: texto`. Las líneas de
     * comentario no cuentan —las que empiezan por [COMMENT_STARTS]—; una línea de código con un comentario
     * al final se mira entera, que es el error barato.
     */
    private fun usesIn(
        path: String,
        text: String,
    ): List<String> = text.lines().mapIndexedNotNull { index, line ->
        val code = line.trim()
        val isComment = COMMENT_STARTS.any { code.startsWith(it) }
        if (!isComment && CONNECTION_APIS.any { it.containsMatchIn(code) }) "$path:${index + 1}: $code" else null
    }

    /** Las de [usesIn] en todas las fuentes de [sources] que no son de [REMOTE_DIR]. */
    private fun connectionUses(sources: Map<String, String>): List<String> = sources
        .filterKeys { !it.startsWith(REMOTE_DIR) }
        .flatMap { (path, text) -> usesIn(path, text) }

    /** Un informe de mentira, con las líneas tal como las escribe AGP. */
    private fun report(vararg lines: String): List<String> = listOf("-- Merging decision tree log ---") + lines

    private companion object {
        /** La que pone `app/build.gradle.kts` en los tests de :app, con la ruta del informe de su variante. */
        const val REPORT_PROPERTY = "lectio.manifestMergerReport"

        const val REMOTE_MODULE = ":qgen:remote"
        const val REMOTE_DIR = "qgen/remote/"

        /** El origen de lo que declara el manifiesto de la propia app, que el informe no pone entre corchetes. */
        const val APP_MODULE = ":app"

        const val INTERNET = "uses-permission#android.permission.INTERNET"
        const val APPLICATION = "application"
        const val CLEARTEXT = "android:usesCleartextTraffic"

        val ORIGIN_PREFIXES = listOf("ADDED from ", "MERGED from ", "INJECTED from ")

        /** Cómo empieza una línea de comentario: el de línea, la apertura de un bloque o una línea de KDoc. */
        val COMMENT_STARTS = listOf("//", "/*", "*")

        /**
         * Las formas de abrir una conexión. `java.net.URL` va con `\b` para no cazar `URLEncoder` ni
         * `URLDecoder`, que solo codifican texto; `URLConnection`, con sus dos subclases de HTTP; los
         * sockets, sin sus excepciones (`SocketTimeoutException` no abre nada); el comodín `java.net.*`,
         * que escondería cualquiera de ellas; y las tres bibliotecas de red que alguien traería antes.
         *
         * Y Jsoup, que entra en la fase 11 para el EPUB (G600) y sabe abrir conexiones sin que nadie importe
         * `java.net`: `Jsoup.connect` y `Jsoup.newSession`, también importadas sueltas; sus clases de
         * conexión, `org.jsoup.Connection` y `org.jsoup.helper.HttpConnection`; su comodín; y `Jsoup.parse`
         * con una URL, que la descarga: cuando el primer argumento es `URL`, `java.net.URL` o `url`, o en la
         * forma de dos argumentos con un plazo en milisegundos (`Jsoup.parse(uri.toURL(), 3000)`). La de una
         * cadena (`Jsoup.parse(html, baseUri)`) y la de un flujo con su codificación no abren nada.
         *
         * Y lo que no lleva el nombre de Jsoup delante (B14): un `Document` —el que da `Jsoup.parse`, y en Kotlin
         * sin importar nada— abre una conexión con `connection()`, y sus formularios con `submit()`, que se
         * alcanzan por `forms()`, por `expectForm` o nombrando `FormElement`. `connection()` y `forms()` se
         * buscan sin argumentos, porque el proyecto tiene un `forms(limit)`; y `forms()` con un punto delante,
         * porque tiene también una lambda `forms` que se llama sin él. Y los alias: la referencia
         * `Jsoup::connect`, el import con `as` y el `typealias`, que dejarían escribir la llamada con otro nombre.
         */
        val CONNECTION_APIS = listOf(
            Regex("""\b(Https?)?URLConnection\b"""),
            Regex("""\bjava\.net\.URL\b"""),
            Regex("""\bopenConnection\("""),
            Regex("""\bjava\.net\.(Server|Datagram)?Socket\b"""),
            Regex("""\bjava\.net\.\*"""),
            Regex("""\b(okhttp3|retrofit2|io\.ktor\.client)\."""),
            Regex("""\bJsoup\s*\.\s*(connect|newSession)\s*\("""),
            Regex("""\borg\.jsoup\.Jsoup\.(connect|newSession)\b"""),
            Regex("""\borg\.jsoup\.(helper\.)?(Http)?Connection\b"""),
            Regex("""\borg\.jsoup\.\*"""),
            Regex("""\bJsoup\s*\.\s*parse\(\s*(URL|java\.net\.URL|url)\b"""),
            Regex("""\bJsoup\s*\.\s*parse\([^,]*,\s*\d[\d_]*L?\s*\)"""),
            Regex("""\bconnection\s*\(\s*\)"""),
            Regex("""\.\s*forms\s*\(\s*\)"""),
            Regex("""\bexpectForm\s*\("""),
            Regex("""\bFormElement\b"""),
            Regex("""\bJsoup\s*::\s*(connect|newSession)\b"""),
            Regex("""\bimport\s+org\.jsoup\.Jsoup\s+as\b"""),
            Regex("""\btypealias\s+\w+\s*=\s*(org\.jsoup\.)?Jsoup\b"""),
        )

        /** El informe real, leído una vez. Sin la propiedad o sin el fichero, falla diciendo por qué. */
        val realReport: List<String> by lazy {
            val path = withClue(
                "falta la propiedad $REPORT_PROPERTY: la pone app/build.gradle.kts en testDebugUnitTest; " +
                    "sin ella no hay informe del fusionado y la guarda de la regla 7 no puede mirar nada",
            ) { System.getProperty(REPORT_PROPERTY).shouldNotBeNull() }
            val file = File(path)
            withClue("el informe del fusionado no está en $path: la guarda de la regla 7 no puede mirar nada") {
                file.isFile shouldBe true
            }
            file.readText().lines()
        }

        /**
         * Todo el código de producción del repositorio (`src/main`, Kotlin y Java), por su ruta relativa a la
         * raíz. No entra en los directorios de salida de Gradle ni en los ocultos: en `.claude/worktrees` hay
         * copias enteras del árbol, con su propio `qgen/remote`, que no empiezan por [REMOTE_DIR].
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

        /**
         * Un directorio oculto, o el `build` de un proyecto de Gradle: el que está junto a su script. Un
         * paquete que se llamara `build` dentro de `src/main` no tiene script al lado y sí se mira.
         */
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
