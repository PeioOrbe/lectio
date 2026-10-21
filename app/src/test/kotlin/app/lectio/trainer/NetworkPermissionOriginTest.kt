package app.lectio.trainer

import app.lectio.trainer.ManifestMergerReport.APP_MODULE
import app.lectio.trainer.ManifestMergerReport.attributeOrigins
import app.lectio.trainer.ManifestMergerReport.elementOrigins
import app.lectio.trainer.ManifestMergerReport.fake
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import org.junit.Test

/**
 * **La regla 7, con guarda automática** (CLAUDE.md): el permiso `INTERNET` y el texto en claro
 * (`android:usesCleartextTraffic`) llegan al manifiesto fusionado de la app **solo** desde los dos módulos de red
 * —`:qgen:remote` (fase 9) y `:data:strength-remote` (fase 12, G802)— y, para `INTERNET`, también desde
 * `okhttp-android`, la biblioteca de red del segundo, **solo si ese módulo también lo trae**; y ningún código de
 * producción fuera de esos dos módulos abre una conexión.
 *
 * Hasta la fase 9 se comprobaba a mano, porque lo único que había que ver era que el permiso **no estaba**. Con un
 * módulo de red en el grafo el permiso está de verdad, y lo que hay que vigilar pasa a ser **de dónde viene**:
 * cualquier dependencia nueva —un SDK, una biblioteca de red— puede traerlo en su manifiesto sin tocar ningún fichero
 * del proyecto, y el fusionado lo uniría a los de los módulos sin quejarse. Mirar el APK ya no basta, porque el APK lo
 * tiene igual en los dos casos.
 *
 * **La excepción de OkHttp** (contrato de la capa B §4.2 y §6.3): su `okhttp-android` declara `INTERNET` en su
 * manifiesto, con un inicializador de `androidx.startup`, y no hay forma de que no lo haga. Se admite **por grupo y
 * artefacto, sin versión** —una subida de Dependabot no rompe la guarda— y **solo junto a `:data:strength-remote`**: la
 * biblioteca de red de un módulo de red, nunca una que llegue por otro camino. Otro artefacto de OkHttp, aunque sea del
 * mismo grupo, no entra.
 *
 * Lo lee del **informe** del fusionado ([ManifestMergerReport], que comparte con `CameraPermissionOriginTest`). Es un
 * test y no una tarea de Gradle por lo mismo que `ForbiddenClaimsTest` y `OptionalPortsTest`: así se prueba en
 * negativo, con informes y fuentes de mentira, y corre en `testDebugUnitTest`, que el CI ya ejecuta.
 *
 * **Lo que no cubre**, dicho para que nadie lo dé por cubierto:
 *  - **A qué host se conectan** los dos módulos. El texto en claro, una vez en el fusionado, vale para toda la app; que
 *    una dirección `http` sea de la red local lo decide `RemoteEndpoint` antes de cada conexión, y eso no se ve en
 *    ningún manifiesto.
 *  - **La guarda de fuentes busca nombres, no llamadas.** Caza las formas de abrir una conexión con la biblioteca
 *    estándar, las tres bibliotecas de red más probables —OkHttp entre ellas, que sigue cazando fuera de los dos
 *    módulos— y Jsoup, escritas con su nombre; un cliente de red nuevo, con otros nombres, lo tiene que ver quien
 *    revise la dependencia. Tampoco mira las líneas de comentario: nombrar `HttpURLConnection` en un KDoc no abre nada.
 *  - **Jsoup se usa en `:data:ingest-epub` para analizar el XHTML de los libros** (fase 11, G600), y Jsoup sabe abrir
 *    conexiones. Lo que la guarda deja pasar es `Jsoup.parse` de una cadena o de un flujo que ya está en memoria; lo
 *    que caza es `Jsoup.connect` y `Jsoup.newSession` —también como referencia, `Jsoup::connect`—, sus clases de
 *    conexión, `Jsoup.parse` con una URL, las dos conexiones que da un documento ya analizado
 *    —`Document.connection()` y los formularios (`forms()`, `expectForm`, `FormElement`), cuyo `submit()` devuelve una
 *    conexión lista— y los alias que esconden el nombre (`import org.jsoup.Jsoup as J`, un `typealias` de `Jsoup`)
 *    (revisión de la capa B de la fase 11, B14). Un `Jsoup.parse(direccion, PLAZO)` con el plazo en una constante no
 *    lo ve: sin tipos, no se distingue de `Jsoup.parse(html, BASE)`. Tampoco un `forms()` llamado sin receptor dentro
 *    de un `with(documento)`: ese patrón necesita el punto delante para no confundirse con una función del proyecto
 *    que se llama igual (`connection()` sí se caza sin punto).
 */
class NetworkPermissionOriginTest {

    @Test
    fun elPermisoInternetSoloLoTraenLosDosModulosDeRedYLaBibliotecaDeUno() {
        val origins = elementOrigins(ManifestMergerReport.real, INTERNET)
        withClue("de dónde llega INTERNET ($origins); solo pueden ser $NETWORK_MODULES y $OKHTTP_ANDROID") {
            internetViolations(origins).shouldBeEmpty()
        }
        withClue("los dos módulos de red tienen que traerlo, cada uno el suyo") {
            origins.shouldNotBeNull().filter { it.startsWith(":") }.toSet() shouldBe NETWORK_MODULES
        }
    }

    @Test
    fun usesCleartextTrafficSoloLoTraenLosDosModulosDeRed() {
        val origins = attributeOrigins(ManifestMergerReport.real, APPLICATION, CLEARTEXT)
        withClue("de dónde llega $CLEARTEXT ($origins); solo pueden ser $NETWORK_MODULES") {
            cleartextViolations(origins).shouldBeEmpty()
        }
    }

    /**
     * **El analizador lee el informe como lo escribe AGP**, comprobado sobre el de verdad y con algo que no es de la
     * regla 7: `POST_NOTIFICATIONS` lo declara el manifiesto de la propia app, cuya línea de origen no lleva corchetes.
     * Si el formato cambiara, las guardas de arriba podrían fallar por el motivo equivocado o, peor, dejar de ver un
     * origen; esto lo diría antes.
     */
    @Test
    fun elAnalizadorLeeElInformeDeVerdad() {
        withClue("POST_NOTIFICATIONS lo declara app/src/main/AndroidManifest.xml") {
            elementOrigins(ManifestMergerReport.real, "uses-permission#android.permission.POST_NOTIFICATIONS")
                .shouldNotBeNull()
                .shouldContain(APP_MODULE)
        }
    }

    /** Un permiso que llega también desde la app o desde una biblioteca no admitida: una violación cada uno. */
    @Test
    fun laGuardaCazaUnInternetDeOtroSitio() {
        val fromApp = fake(
            INTERNET,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:20:5-67",
            "MERGED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            "MERGED from [:data:strength-remote] C:\\lectio\\data\\strength-remote\\build\\AndroidManifest.xml:20:5-67",
            "\tandroid:name",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:20:22-64",
        )
        // OkHttp 4 no es `okhttp-android`: el mismo grupo no basta, y además llega sin el módulo de la fuerza.
        val fromLibrary = fake(
            INTERNET,
            "ADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            "MERGED from [:data:strength-remote] C:\\lectio\\data\\strength-remote\\build\\AndroidManifest.xml:20:5-67",
            "MERGED from [com.squareup.okhttp3:okhttp:4.12.0] C:\\gradle\\okhttp-4.12.0\\AndroidManifest.xml:3:5-67",
            "\tandroid:name",
            "\t\tADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:22-64",
        )

        internetViolations(elementOrigins(fromApp, INTERNET)).also {
            it shouldHaveSize 1
            it.single() shouldContain APP_MODULE
        }
        internetViolations(elementOrigins(fromLibrary, INTERNET)).also {
            it shouldHaveSize 1
            it.single() shouldContain "com.squareup.okhttp3:okhttp:4.12.0"
        }
    }

    /**
     * **`okhttp-android` solo entra con `:data:strength-remote`**, y con cualquier versión. Sin el módulo, la misma
     * línea es una violación —y además falta el módulo—: OkHttp habría llegado al grafo por otro camino, que es justo
     * lo que la regla 7 no deja.
     */
    @Test
    fun okHttpAndroidSoloEntraJuntoAlModuloDeLaFuerza() {
        val withModule = fake(
            INTERNET,
            "ADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            "MERGED from [:data:strength-remote] C:\\lectio\\data\\strength-remote\\build\\AndroidManifest.xml:20:5-67",
            "MERGED from [com.squareup.okhttp3:okhttp-android:5.5.0] C:\\gradle\\okhttp\\AndroidManifest.xml:3:5-67",
        )
        withClue("con el módulo de la fuerza, la biblioteca de OkHttp que trae su INTERNET está admitida") {
            internetViolations(elementOrigins(withModule, INTERNET)).shouldBeEmpty()
        }
        val otherVersion = withModule.map { it.replace("okhttp-android:5.5.0", "okhttp-android:5.9.1") }
        withClue("por grupo y artefacto, sin versión: una subida de Dependabot no rompe la guarda") {
            internetViolations(elementOrigins(otherVersion, INTERNET)).shouldBeEmpty()
        }

        val withoutModule = withModule.filterNot { ":data:strength-remote" in it }
        withClue("sin el módulo de la fuerza, OkHttp habría llegado por otro camino") {
            internetViolations(elementOrigins(withoutModule, INTERNET)).also { violations ->
                violations shouldHaveSize 2
                violations.single { "okhttp-android" in it } shouldContain "llega también desde"
                violations.single { STRENGTH_REMOTE_MODULE in it } shouldContain "falta"
            }
        }
    }

    /**
     * Lo que va **después** del bloque del permiso no es suyo: el siguiente elemento empieza en la columna 0 sin
     * «from». Sin ese corte, el permiso de WorkManager que sigue al de INTERNET contaría como origen de INTERNET y la
     * guarda fallaría con una biblioteca que no lo trae; o, al revés, no vería el final.
     */
    @Test
    fun elBloqueDeUnPermisoAcabaEnElSiguienteElemento() {
        val lines = fake(
            INTERNET,
            "ADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            "\tandroid:name",
            "\t\tADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:22-64",
            "uses-permission#android.permission.WAKE_LOCK",
            "ADDED from [androidx.work:work-runtime:2.12.0] C:\\gradle\\work-runtime\\AndroidManifest.xml:23:5-68",
        )

        elementOrigins(lines, INTERNET) shouldBe setOf(QGEN_REMOTE_MODULE)
    }

    /** El texto en claro, igual: puesto también por la app, es una violación. */
    @Test
    fun laGuardaCazaUnTextoEnClaroDeOtroSitio() {
        val lines = fake(
            APPLICATION,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:51:5-141:19",
            "MERGED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:22:5-58",
            "\tandroid:label",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:56:9-41",
            "\t$CLEARTEXT",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:57:9-44",
            "\t\tMERGED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:22:18-55",
            "\t\tMERGED from [:data:strength-remote] C:\\lectio\\data\\strength-remote\\AndroidManifest.xml:22:18-55",
            "\tandroid:theme",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:58:9-44",
            "activity#app.lectio.trainer.MainActivity",
        )

        attributeOrigins(lines, APPLICATION, CLEARTEXT) shouldBe NETWORK_MODULES + APP_MODULE
        cleartextViolations(attributeOrigins(lines, APPLICATION, CLEARTEXT)).also {
            it shouldHaveSize 1
            it.single() shouldContain APP_MODULE
        }
    }

    /**
     * Que **falte** también es una violación: querría decir que un módulo de red se salió del grafo de `:app`, y
     * entonces su función —el modelo del PC o el directo de la fuerza— no podría enviar nada aunque la pantalla dijera
     * que sí. Sin ninguno de los dos, y con uno solo.
     */
    @Test
    fun laGuardaCazaQueFalteElPermisoOUnoDeLosDosModulos() {
        val none = fake(
            "uses-permission#android.permission.POST_NOTIFICATIONS",
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:49:5-77",
            APPLICATION,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:51:5-141:19",
            "\tandroid:label",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:56:9-41",
        )
        internetViolations(elementOrigins(none, INTERNET)).shouldNotBeEmpty()
        cleartextViolations(attributeOrigins(none, APPLICATION, CLEARTEXT)).shouldNotBeEmpty()

        val onlyQgen = fake(
            INTERNET,
            "ADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:20:5-67",
            APPLICATION,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:51:5-141:19",
            "\t$CLEARTEXT",
            "\t\tADDED from [:qgen:remote] C:\\lectio\\qgen\\remote\\build\\AndroidManifest.xml:22:18-55",
        )
        internetViolations(elementOrigins(onlyQgen, INTERNET)).single() shouldContain STRENGTH_REMOTE_MODULE
        withClue("el atributo con un solo origen admitido vale: es como lo escribe el informe con los dos módulos") {
            cleartextViolations(attributeOrigins(onlyQgen, APPLICATION, CLEARTEXT)).shouldBeEmpty()
        }

        val onlyStrength = onlyQgen.map { it.replace(":qgen:remote", STRENGTH_REMOTE_MODULE) }
        internetViolations(elementOrigins(onlyStrength, INTERNET)).single() shouldContain QGEN_REMOTE_MODULE
    }

    @Test
    fun ningunCodigoDeProduccionFueraDeLosDosModulosDeRedAbreConexiones() {
        withClue("se leyeron fuentes de producción de :app: si no, la guarda pasaría en vacío") {
            productionSources.keys.any { it.startsWith("app/src/main/") } shouldBe true
        }
        withClue("código de producción fuera de $NETWORK_DIRS que abre conexiones (regla 7)") {
            connectionUses(productionSources).shouldBeEmpty()
        }

        // Probado en negativo: la misma línea que usa el transporte de :qgen:remote, puesta en :domain; y OkHttp en
        // :data:strength, el hermano del módulo de red cuyo nombre empieza igual —un prefijo sin la barra lo dejaría
        // pasar— y en la pantalla de la fuerza.
        val leaks = listOf(
            "domain/src/main/kotlin/app/lectio/domain/Leak.kt" to "import java.net.HttpURLConnection\n",
            "data/strength/src/main/kotlin/app/lectio/data/strength/Leak.kt" to "import okhttp3.OkHttpClient\n",
            "feature/strength/src/main/kotlin/app/lectio/feature/strength/Leak.kt" to "import okhttp3.Request\n",
        )
        leaks.forEach { (path, text) ->
            withClue("con una conexión en $path la guarda tiene que fallar: si no, no mira") {
                connectionUses(productionSources + (path to text)).single() shouldContain "$path:1"
            }
        }
    }

    /**
     * **Los patrones cazan el código de verdad**: los dos módulos de red abren sus conexiones con ellos —`:qgen:remote`
     * con la biblioteca estándar y `:data:strength-remote` con OkHttp—, así que mirados sin excluirlos tienen que
     * salir. Si alguien reescribe uno de los dos transportes con otros nombres, esto falla y avisa de que la lista de
     * [CONNECTION_APIS] se ha quedado vieja.
     */
    @Test
    fun losPatronesCazanElTransporteDeLosDosModulosDeRed() {
        NETWORK_DIRS.forEach { dir ->
            val sources = productionSources.filterKeys { it.startsWith(dir) }
            withClue("se leyeron las fuentes de $dir") { sources.keys.shouldNotBeEmpty() }
            withClue("el transporte de $dir abre conexiones y los patrones no lo ven") {
                sources.flatMap { (path, text) -> usesIn(path, text) }.shouldNotBeEmpty()
            }
        }
    }

    /** Los dos directorios que la guarda admite, y ninguno más: escritos a mano, como la regla 7. */
    @Test
    fun laGuardaDeFuentesAdmiteLosDosModulosDeRedYNingunoMas() {
        NETWORK_DIRS shouldContainExactlyInAnyOrder listOf("qgen/remote/", "data/strength-remote/")
        withClue("cada directorio admitido es el de un módulo que el fusionado nombra como origen") {
            NETWORK_DIRS.map { ":" + it.trimEnd('/').replace('/', ':') }.toSet() shouldBe NETWORK_MODULES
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
            "import okhttp3.WebSocket",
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
     * Qué está mal en [origins] para `INTERNET`: que no esté, que falte alguno de los dos módulos de red, o cada origen
     * que no sea uno de ellos ni la biblioteca admitida —`okhttp-android`, y solo con `:data:strength-remote`—.
     */
    private fun internetViolations(origins: Set<String>?): List<String> {
        if (origins.isNullOrEmpty()) return listOf("INTERNET no está en el fusionado: los módulos de red se han salido")
        val admittedLibraries = if (STRENGTH_REMOTE_MODULE in origins) {
            origins.filter { ManifestMergerReport.withoutVersion(it) == OKHTTP_ANDROID }.toSet()
        } else {
            emptySet()
        }
        return (NETWORK_MODULES - origins).map { "INTERNET: falta el de $it, que se ha salido del grafo de :app" } +
            (origins - NETWORK_MODULES - admittedLibraries).map { "INTERNET llega también desde $it" }
    }

    /**
     * Lo mismo para el texto en claro, sin biblioteca admitida. Para el **atributo**, un origen de los admitidos
     * basta, y es lo único que se puede pedir: cuando dos bibliotecas lo declaran con el mismo valor, el informe nombra
     * solo la primera que lo fusionó —comprobado sobre el de verdad el 17-10-2026: sale `:data:strength-remote` y no
     * `:qgen:remote`—. Que los dos módulos sigan en el grafo lo dice [internetViolations], porque `INTERNET` es un
     * elemento y el informe lleva un origen por cada uno.
     */
    private fun cleartextViolations(origins: Set<String>?): List<String> {
        if (origins.isNullOrEmpty()) return listOf("$CLEARTEXT no está en el fusionado: los módulos de red se salieron")
        return (origins - NETWORK_MODULES).map { "$CLEARTEXT llega también desde $it" }
    }

    /**
     * Cada línea de [text] que usa una de [CONNECTION_APIS], como `ruta:línea: texto`. Las líneas de comentario no
     * cuentan —las que empiezan por [COMMENT_STARTS]—; una línea de código con un comentario al final se mira entera,
     * que es el error barato.
     */
    private fun usesIn(
        path: String,
        text: String,
    ): List<String> = text.lines().mapIndexedNotNull { index, line ->
        val code = line.trim()
        val isComment = COMMENT_STARTS.any { code.startsWith(it) }
        if (!isComment && CONNECTION_APIS.any { it.containsMatchIn(code) }) "$path:${index + 1}: $code" else null
    }

    /** Las de [usesIn] en todas las fuentes de [sources] que no son de [NETWORK_DIRS]. */
    private fun connectionUses(sources: Map<String, String>): List<String> = sources
        .filterKeys { path -> NETWORK_DIRS.none { path.startsWith(it) } }
        .flatMap { (path, text) -> usesIn(path, text) }

    private companion object {
        const val QGEN_REMOTE_MODULE = ":qgen:remote"
        const val STRENGTH_REMOTE_MODULE = ":data:strength-remote"

        /** Los dos módulos de los que pueden llegar `INTERNET` y el texto en claro (regla 7, fase 12). */
        val NETWORK_MODULES = setOf(QGEN_REMOTE_MODULE, STRENGTH_REMOTE_MODULE)

        /** Sus directorios, con la barra: `data/strength` sin ella también casaría con `data/strength-remote`. */
        val NETWORK_DIRS = listOf("qgen/remote/", "data/strength-remote/")

        /** La biblioteca que trae su propio `INTERNET`, por grupo y artefacto: la de red de `:data:strength-remote`. */
        const val OKHTTP_ANDROID = "com.squareup.okhttp3:okhttp-android"

        const val INTERNET = "uses-permission#android.permission.INTERNET"
        const val APPLICATION = "application"
        const val CLEARTEXT = "android:usesCleartextTraffic"

        /** Cómo empieza una línea de comentario: el de línea, la apertura de un bloque o una línea de KDoc. */
        val COMMENT_STARTS = listOf("//", "/*", "*")

        /**
         * Las formas de abrir una conexión. `java.net.URL` va con `\b` para no cazar `URLEncoder` ni `URLDecoder`, que
         * solo codifican texto; `URLConnection`, con sus dos subclases de HTTP; los sockets, sin sus excepciones
         * (`SocketTimeoutException` no abre nada); el comodín `java.net.*`, que escondería cualquiera de ellas; y las
         * tres bibliotecas de red que alguien traería antes, OkHttp entre ellas.
         *
         * Y Jsoup, que entra en la fase 11 para el EPUB (G600) y sabe abrir conexiones sin que nadie importe
         * `java.net`: `Jsoup.connect` y `Jsoup.newSession`, también importadas sueltas; sus clases de conexión,
         * `org.jsoup.Connection` y `org.jsoup.helper.HttpConnection`; su comodín; y `Jsoup.parse` con una URL, que la
         * descarga: cuando el primer argumento es `URL`, `java.net.URL` o `url`, o en la forma de dos argumentos con un
         * plazo en milisegundos (`Jsoup.parse(uri.toURL(), 3000)`). La de una cadena (`Jsoup.parse(html, baseUri)`) y
         * la de un flujo con su codificación no abren nada.
         *
         * Y lo que no lleva el nombre de Jsoup delante (B14): un `Document` —el que da `Jsoup.parse`, y en Kotlin sin
         * importar nada— abre una conexión con `connection()`, y sus formularios con `submit()`, que se alcanzan por
         * `forms()`, por `expectForm` o nombrando `FormElement`. `connection()` y `forms()` se buscan sin argumentos,
         * porque el proyecto tiene un `forms(limit)`; y `forms()` con un punto delante, porque tiene también una lambda
         * `forms` que se llama sin él. Y los alias: la referencia `Jsoup::connect`, el import con `as` y el
         * `typealias`, que dejarían escribir la llamada con otro nombre.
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

        /**
         * Todo el código de producción del repositorio (`src/main`, Kotlin y Java), por su ruta relativa a la raíz. No
         * entra en los directorios de salida de Gradle ni en los ocultos: en `.claude/worktrees` hay copias enteras del
         * árbol, con sus propios módulos de red, que no empiezan por [NETWORK_DIRS].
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
         * Un directorio oculto, o el `build` de un proyecto de Gradle: el que está junto a su script. Un paquete que se
         * llamara `build` dentro de `src/main` no tiene script al lado y sí se mira.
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
