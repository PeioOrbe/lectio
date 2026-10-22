package app.lectio.trainer.navigation

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Cada destino registrado tiene **por dónde llegar**: alguien navega a él, es el de arranque o se abre
 * por su deep link.
 *
 * `LectioNavGraphTest` compara lo declarado con lo registrado, y las dos listas pueden cuadrar mientras
 * la pantalla es **inalcanzable**: basta con que nadie la enlace. Eso no lo ve el test de la pantalla
 * —el módulo se prueba solo— ni ninguna captura, y es la forma del defecto que la fase 6 encontró en el
 * emulador y no en 263 suites en verde (docs/09 §13).
 *
 * Se mira el **código fuente** de `:app`, al revés que [NavigationClasspath]: en el `.class`,
 * `navigate(Stats)` y `composable<Stats>` dejan el mismo nombre en el pozo de constantes, así que lo
 * compilado no distingue registrar de enlazar, que es justo la diferencia que esto busca.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ReachableDestinationsTest {

    @Test
    fun todoDestinoRegistradoTienePorDóndeLlegar() {
        val source = navigationSource()
        withClue("no se leyó ningún fuente de :app: el test estaría pasando en vacío") {
            source.isBlank() shouldBe false
        }
        val orphans = orphansOf(source)
        withClue("registrados y sin por dónde llegar: $orphans (los admitidos, en UNREACHABLE)") {
            orphans shouldBe UNREACHABLE.keys.toSortedSet()
        }
    }

    /**
     * **La guarda sigue cazando lo que cazaba**, comprobado quitando lo que arregla el defecto en vez de
     * confiando en que la lista de excepciones vacía signifique algo.
     *
     * `Stats` llevaba desde la fase 3 registrado, declarado y sin que nadie navegara a él (G293), y esta
     * guarda lo llevaba como excepción nombrada. La fase 7 le dio entrada («Ver detalle» del resumen,
     * docs/07 §7.4) y la excepción se fue. Si con la excepción fuera la comprobación de arriba pasara por
     * otro motivo —un `navigate` que se le colara, una expresión regular que dejara de casar—, el arreglo
     * se podría deshacer sin que nada fallara: esto lo impide borrando del fuente **todas** las llamadas
     * que llevan a él y exigiendo que el destino vuelva a salir huérfano.
     */
    @Test
    fun laGuardaCazaUnDestinoAlQueNadieNavega() {
        val withoutEntry = Regex("""navigate\s*\(\s*Stats""").replace(navigationSource(), "navigate(Removed")
        withClue("sin ninguna de sus entradas, Stats tiene que volver a salir huérfano: si no, no mira") {
            orphansOf(withoutEntry) shouldContain Stats::class.java.simpleName
        }
    }

    /**
     * **Alcanzable no es usable, y esto es lo que la guarda de arriba no puede ver.**
     *
     * Con solo el «Ver detalle» del resumen (docs/07 §7.4), `Stats` ya contaba como alcanzable: alguien
     * navega a él. Pero ese resumen solo existe justo después de cerrar una sesión y guardar la fatiga, así
     * que para mirar el panel había que **terminar una sesión entera**, y recién instalada la app no había
     * ninguna forma de abrirlo. La entrada de la barra superior del inicio (docs/07 §8, decidida el
     * 26-09-2026) es la que está siempre a un toque, y borrarla dejaría la comprobación de arriba en verde.
     *
     * Por eso se mira **esa** llamada por su nombre: el `onOpenStats` del inicio es el único sitio donde
     * `LectioNavHost` la escribe, y sin él el panel vuelve a costar una sesión.
     */
    @Test
    fun elPanelSeAbreDesdeElInicioYNoSoloAlTerminarUnaSesión() {
        withClue("el inicio se quedó sin su entrada al panel: volvería a costar una sesión entera") {
            HOME_TO_STATS.containsMatchIn(navigationSource()) shouldBe true
        }
    }

    /**
     * **Lo mismo para la lista de experimentos** (docs/02 §4, fase 8), que recorrió los tres pasos del
     * defecto: declarado desde la fase 0, registrado sobre una pantalla vacía hasta la fase 8, y hasta
     * ahora nombrado en [UNREACHABLE] como excepción admitida.
     *
     * La entrada del inicio es la **única**, así que aquí no hay que distinguirla de otra por lo que pide
     * —como sí hace [HOME_TO_STATS]—: basta con que `onOpenExperiments` lleve a `navigate(Experiments)`.
     * Si algún día hay una segunda entrada, esta comprobación sigue valiendo para la del inicio, que es la
     * que garantiza el «cuando quieras».
     */
    @Test
    fun laListaDeExperimentosSeAbreDesdeElInicioYNoColgandoDeOtraPantalla() {
        withClue("el inicio se quedó sin su entrada a Experimentos: volvería a ser un destino sin puerta") {
            HOME_TO_EXPERIMENTS.containsMatchIn(navigationSource()) shouldBe true
        }
    }

    /**
     * **Y la fuerza** (fase 12, G764): la entrada del inicio es la única que tiene la de publicación —el
     * acceso directo de Lectio dev (G761) no cuenta—, así que se mira por su nombre, como la de Experimentos.
     */
    @Test
    fun laFuerzaSeAbreDesdeElInicio() {
        withClue("el inicio se quedó sin su entrada a la fuerza: en la de publicación no habría ninguna") {
            HOME_TO_STRENGTH.containsMatchIn(navigationSource()) shouldBe true
        }
    }

    /**
     * Y que la comprobación de arriba no pasa por casualidad: **sin ninguna llamada a `navigate(Experiments)`
     * el destino vuelve a salir huérfano.**
     *
     * Se prueba por separado de [laGuardaCazaUnDestinoAlQueNadieNavega] porque `Experiments` estrena algo
     * que `Stats` no tiene: dos destinos hermanos cuyo nombre **empieza igual**, `ExperimentSetup` y
     * `ExperimentRun`. Una expresión regular sin frontera de palabra los borraría también, y entonces los
     * tres saldrían huérfanos y el test pasaría por el motivo equivocado. Aquí se exige exactamente uno.
     */
    @Test
    fun laGuardaCazaLaListaDeExperimentosSinSuEntrada() {
        val withoutEntry = Regex("""navigate\s*\(\s*Experiments\b""").replace(navigationSource(), "navigate(Removed")
        withClue("sin su entrada, Experiments tiene que volver a salir huérfano: si no, esto no mira") {
            orphansOf(withoutEntry) shouldBe sortedSetOf(Experiments::class.java.simpleName)
        }
    }

    /**
     * **El cuestionario del libro se abre desde la ficha, cuando quieras** (fase 9), y no solo al terminar el
     * libro.
     *
     * Tiene tres entradas y solo una sirve para esto. La del resumen de una tanda de corrido existe **al parar**:
     * con el libro entero al llegar al final, o con el último capítulo que la tanda dejó leído entero (fase 11,
     * G609). Las del lector en páginas (fase 11, `openQuizOverPages`) existen en su página «Fin», en la de «Fin
     * del capítulo» y en el índice, con un capítulo leído. Con ellas solas el cuestionario sería alcanzable —la
     * comprobación de huérfanos pasaría— y no usable: para ver las preguntas de lo leído del libro habría que
     * llegar a su final. Es [elPanelSeAbreDesdeElInicioYNoSoloAlTerminarUnaSesión] con otro destino.
     *
     * La de la ficha y la del resumen se escriben con el mismo nombre, `onOpenBookQuiz`, y la de la ficha al lado de
     * la biblioteca en la tableta también (G659), así que buscar solo el nombre no las distingue; se busca **dentro
     * del bloque de la ficha** ([TEXT_DETAIL_TO_BOOK_QUIZ]), y
     * [sinLaEntradaDeLaFichaElCuestionarioSigueAlcanzablePeroEstoLoVe] comprueba que las otras no la tapan.
     */
    @Test
    fun elCuestionarioDelLibroSeAbreDesdeLaFichaYNoSoloAlTerminarElLibro() {
        withClue("la ficha se quedó sin su entrada al cuestionario del libro: habría que acabar el libro para verlo") {
            TEXT_DETAIL_TO_BOOK_QUIZ.containsMatchIn(navigationSource()) shouldBe true
        }
    }

    /**
     * La comprobación de arriba **no la satisfacen las entradas de los lectores**: se borra del fuente solo la de
     * la ficha y se exige que el cuestionario siga alcanzable —las del resumen de la tanda y del lector en páginas
     * siguen ahí, y la guarda de huérfanos no ve nada— y que la comprobación con nombre deje de casar. Si casara,
     * se podría borrar la entrada de la ficha sin que nada fallara.
     */
    @Test
    fun sinLaEntradaDeLaFichaElCuestionarioSigueAlcanzablePeroEstoLoVe() {
        val source = navigationSource()
        val withoutDetailEntry = DETAIL_BOOK_QUIZ_ENTRY.replace(source, "\$1")
        withClue("no se encontró la entrada de la ficha que borrar: esto no estaría probando nada") {
            withoutDetailEntry shouldNotBe source
        }
        withClue("las de los lectores siguen: la guarda de huérfanos no lo nota, y por eso hace falta esta") {
            orphansOf(withoutDetailEntry) shouldBe UNREACHABLE.keys.toSortedSet()
        }
        withClue("las entradas de los lectores no pueden pasar por la de la ficha") {
            TEXT_DETAIL_TO_BOOK_QUIZ.containsMatchIn(withoutDetailEntry) shouldBe false
        }
    }

    /**
     * Y sin **ninguna** de sus tres entradas, el cuestionario del libro vuelve a salir huérfano, y solo él: la
     * frontera de palabra evita arrastrar a otro destino cuyo nombre empiece igual.
     */
    @Test
    fun laGuardaCazaElCuestionarioDelLibroSinSusEntradas() {
        val withoutEntries = Regex("""navigate\s*\(\s*BookQuiz\b""").replace(navigationSource(), "navigate(Removed")
        withClue("sin sus entradas, BookQuiz tiene que volver a salir huérfano: si no, esto no mira") {
            orphansOf(withoutEntries) shouldBe sortedSetOf(BookQuiz::class.java.simpleName)
        }
    }

    /**
     * **Un solo cuestionario del libro aunque se toque dos veces, por cualquiera de sus entradas** (R6 de la
     * revisión adversarial). `StartBookQuiz` no tiene cerrojo: dos `BookQuiz` en la pila son dos cuestionarios
     * del mismo alcance, y quien entrega el de arriba cae en el de abajo. La ficha ya navegaba con
     * `launchSingleTop`; la del resumen de la tanda, no, y su `popUpTo<Reader>` no la protegía: el segundo toque
     * llega con el lector ya fuera de la pila y no encuentra nada que quitar.
     *
     * Se mira **cada** `onOpenBookQuiz = {` de `:app`, no uno: una comprobación que se conformara con encontrar
     * `launchSingleTop` en alguna pasaría con la del lector sin él, que es el defecto. Queda una sola lambda, la del
     * resumen: las dos fichas —la de pantalla completa y la de al lado de la biblioteca— pasan `openBookQuiz` **por
     * referencia** (G660), y la del lector en páginas, `openQuizOverPages`; a esas funciones las miran
     * [laEntradaDeLasFichasAlCuestionarioNoApilaDosAunqueSeToqueDosVeces] y
     * [elCuestionarioSobreLasPáginasNoApilaDosAunqueSeToqueDosVeces].
     */
    @Test
    fun laEntradaDelResumenAlCuestionarioDelLibroNoApilaDosAunqueSeToqueDosVeces() {
        val entries = bookQuizEntries(navigationSource())
        withClue("se esperaba una sola lambda, la del resumen de la tanda: $entries") {
            entries.size shouldBe 1
            entries.count { READER_POP_UP in it } shouldBe 1
        }
        entries.forEach { entry ->
            withClue("sin launchSingleTop, un doble toque apila dos cuestionarios del libro:\n$entry") {
                SINGLE_TOP.containsMatchIn(entry) shouldBe true
            }
        }
    }

    /**
     * Y que la comprobación de arriba **ve** una entrada sin la protección: se le quita `launchSingleTop` a la del
     * resumen de la tanda —la que no lo tenía— y tiene que salir desprotegida.
     */
    @Test
    fun laGuardaDelDobleToqueCazaLaEntradaDelLectorSinLaunchSingleTop() {
        val source = navigationSource()
        val reader = bookQuizEntries(source).single { READER_POP_UP in it }
        val unprotected = source.replace(reader, SINGLE_TOP.replace(reader, ""))
        withClue("no se encontró el launchSingleTop del lector que quitar: esto no estaría probando nada") {
            unprotected shouldNotBe source
        }
        withClue("sin él, la del lector tiene que salir desprotegida") {
            bookQuizEntries(unprotected).map { SINGLE_TOP.containsMatchIn(it) } shouldBe listOf(false)
        }
    }

    /**
     * **Las dos fichas abren el cuestionario por `openBookQuiz`** (G660), que lleva `launchSingleTop`: es lo único que
     * impide que un doble toque en la tarjeta apile dos, porque desde la ficha no hay nada que quitar de debajo.
     */
    @Test
    fun laEntradaDeLasFichasAlCuestionarioNoApilaDosAunqueSeToqueDosVeces() {
        withClue("sin launchSingleTop, un doble toque en la tarjeta de la ficha apila dos cuestionarios del libro") {
            isSingleTopQuiz(navigationSource(), FROM_DETAIL) shouldBe true
        }
    }

    /** La comprobación de arriba **ve** la función sin la protección, que es como habría salido escrita a mano. */
    @Test
    fun laGuardaDelDobleToqueCazaElCuestionarioDeLasFichasSinLaunchSingleTop() {
        val source = navigationSource()
        val body = source.functionBody(FROM_DETAIL)
        val unprotected = source.replace(body, SINGLE_TOP.replace(body, ""))
        withClue("no se encontró el launchSingleTop de $FROM_DETAIL que quitar: esto no estaría probando nada") {
            unprotected shouldNotBe source
        }
        withClue("sin él, la guarda tiene que dar la entrada por desprotegida") {
            isSingleTopQuiz(unprotected, FROM_DETAIL) shouldBe false
        }
    }

    /**
     * **Y la tercera entrada, la del lector en páginas** (fase 11): las preguntas de un capítulo o del libro se
     * abren **encima** de las páginas con `openQuizOverPages`, que es a lo que el destino del lector pasa su
     * `onOpenQuiz` (lo vigila la tabla `WIRING` de `LectioNavGraphTest`). Sin `popUpTo` que la proteja ni nada que
     * quitar, `launchSingleTop` es lo único que impide que un doble toque apile dos.
     */
    @Test
    fun elCuestionarioSobreLasPáginasNoApilaDosAunqueSeToqueDosVeces() {
        withClue("sin launchSingleTop, un doble toque en las preguntas desde las páginas apila dos cuestionarios") {
            isSingleTopQuiz(navigationSource(), OVER_PAGES) shouldBe true
        }
    }

    /** La comprobación de arriba **ve** la función sin la protección, que es como habría salido escrita a mano. */
    @Test
    fun laGuardaDelDobleToqueCazaElCuestionarioSobreLasPáginasSinLaunchSingleTop() {
        val source = navigationSource()
        val body = source.functionBody(OVER_PAGES)
        val unprotected = source.replace(body, SINGLE_TOP.replace(body, ""))
        withClue("no se encontró el launchSingleTop de $OVER_PAGES que quitar: esto no estaría probando nada") {
            unprotected shouldNotBe source
        }
        withClue("sin él, la guarda tiene que dar la entrada por desprotegida") {
            isSingleTopQuiz(unprotected, OVER_PAGES) shouldBe false
        }
    }

    /**
     * **El lector en páginas se abre desde la ficha** (fase 11), y es lo que lo saca de huérfano: `readInPages` es la
     * única función que navega a él, y la ficha, su única entrada («Leer en páginas»). Que haya un `navigate` no
     * basta: la guarda de huérfanos lo ve aunque nadie llame a la función, así que se mira también la llamada de la
     * ficha, como [elCuestionarioDelLibroSeAbreDesdeLaFichaYNoSoloAlTerminarElLibro] con su entrada.
     */
    @Test
    fun elLectorEnPáginasSeAbreDesdeLaFicha() {
        withClue("la ficha se quedó sin «Leer en páginas»: el lector cómodo no tendría por dónde abrirse") {
            TEXT_DETAIL_TO_PAGES.containsMatchIn(navigationSource()) shouldBe true
        }
    }

    /**
     * Las dos mitades de arriba, en negativo: sin el `navigate` de `readInPages`, `BookReader` vuelve a salir
     * huérfano, y solo él; y sin la llamada de la ficha, la guarda de huérfanos no lo nota —el `navigate` sigue en la
     * función— y la comprobación con nombre sí.
     */
    @Test
    fun laGuardaCazaElLectorEnPáginasSinSuEntrada() {
        val source = navigationSource()
        val withoutNavigate = Regex("""navigate\s*\(\s*BookReader\b""").replace(source, "navigate(Removed")
        withClue("no se encontró el navigate al lector en páginas que borrar: esto no estaría probando nada") {
            withoutNavigate shouldNotBe source
        }
        withClue("sin readInPages, BookReader tiene que volver a salir huérfano: si no, esto no mira") {
            orphansOf(withoutNavigate) shouldBe sortedSetOf(BookReader::class.java.simpleName)
        }

        val withoutDetailEntry = DETAIL_PAGES_ENTRY.replace(source, "")
        withClue("no se encontró la entrada de la ficha que borrar: esto no estaría probando nada") {
            withoutDetailEntry shouldNotBe source
        }
        withClue("la guarda de huérfanos no ve que la ficha ya no llama a readInPages, y por eso hace falta la otra") {
            orphansOf(withoutDetailEntry) shouldBe UNREACHABLE.keys.toSortedSet()
            TEXT_DETAIL_TO_PAGES.containsMatchIn(withoutDetailEntry) shouldBe false
        }
    }

    /**
     * El cuerpo de la función [name] —`openQuizOverPages` u `openBookQuiz`— abre el cuestionario y lleva
     * `launchSingleTop`.
     */
    private fun isSingleTopQuiz(
        source: String,
        name: String,
    ): Boolean {
        val body = source.functionBody(name)
        return BOOK_QUIZ_NAVIGATE.containsMatchIn(body) && SINGLE_TOP.containsMatchIn(body)
    }

    /** El cuerpo de `fun NavController.[name](…)`, de su primera llave a la que la cierra. */
    private fun String.functionBody(name: String): String {
        val at = indexOf("fun NavController.$name(")
        check(at >= 0) { "no está la función $name" }
        val open = indexOf('{', at)
        var depth = 0
        for (i in open until length) {
            when (this[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return substring(open, i + 1)
            }
        }
        error("llave sin cerrar en $name")
    }

    /**
     * El cuerpo de cada `onOpenBookQuiz = { … }` del fuente, en su orden, con las llaves emparejadas: una regex
     * con `[^}]*` se pararía en la llave del `popUpTo { … }` de dentro y no vería lo que va detrás.
     */
    private fun bookQuizEntries(source: String): List<String> = BOOK_QUIZ_LAMBDA.findAll(source).map { match ->
        val open = match.range.last
        var depth = 0
        var end = open
        do {
            when (source[end]) {
                '{' -> depth++
                '}' -> depth--
            }
            end++
        } while (depth > 0 && end < source.length)
        source.substring(match.range.first, end)
    }.toList()

    /**
     * **Importar un fichero y pegar un texto llevan a la ficha del texto** (G902), y no al lector: desde ella se
     * elige leer en páginas o en RSVP de corrido, y nada se abre ni mueve el marcador sin tocar un botón. Hasta el
     * 22-10-2026 llevaban al RSVP de corrido (fase 9), que arrancaba solo.
     *
     * La ficha y el lector eran alcanzables antes y lo siguen siendo, así que la guarda de huérfanos no distingue
     * adónde va cada pantalla al terminar: la diferencia está en **qué llamada** hacen las dos. Cómo deja la pila
     * cada una lo prueba `LectioNavGraphTest`; esto, que son esas y no otras las que se llaman.
     */
    @Test
    fun importarYPegarLlevanALaFichaDelTexto() {
        val source = navigationSource()
        withClue("importar un fichero no lleva a la ficha del texto") {
            IMPORT_TO_DETAIL.containsMatchIn(source) shouldBe true
        }
        withClue("pegar un texto no lleva a la ficha del texto") {
            PASTE_TO_DETAIL.containsMatchIn(source) shouldBe true
        }
    }

    /**
     * Los destinos registrados a los que no llega nadie: ni un `navigate`, ni un deep link, ni ser el de
     * arranque. Se saca del **fuente** que se le pase, que es lo que permite comprobar la guarda en negativo.
     */
    private fun orphansOf(source: String): Set<String> {
        val linked = NAVIGATE.findAll(source).map { it.groupValues[1] }.toSet()
        val byDeepLink = DEEP_LINK.findAll(source).map { it.groupValues[1] }.toSet()
        val reachable = linked + byDeepLink + Home::class.java.simpleName
        val declared = NavigationClasspath.routeClasses.map { it.simpleName }.toSet()
        return (declared - reachable).toSortedSet()
    }

    @Test
    fun cadaExcepciónLlevaSuMotivo() {
        UNREACHABLE.filterValues { it.isBlank() }.keys.shouldBeEmpty()
    }

    @Test
    fun ningunaExcepciónSobra() {
        val declared = NavigationClasspath.routeClasses.map { it.simpleName }.toSet()
        withClue("UNREACHABLE nombra destinos que ya no existen: se quedarían tapando un hueco") {
            (UNREACHABLE.keys - declared).shouldBeEmpty()
        }
    }

    /** Todo el Kotlin de `:app`, concatenado: las llamadas a `navigate` viven solo aquí. */
    private fun navigationSource(): String {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        return File(dir, "app/src/main/kotlin").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }
    }

    private companion object {
        /** `navigate(Reader(…))`, `navigate(Stats)`; también recoge variables, que no son destinos. */
        val NAVIGATE = Regex("""navigate\s*[(<]\s*(\w+)""")

        /** `composable<Calibration>(deepLinks = …)`: se llega desde fuera de la app (docs/08 §7). */
        val DEEP_LINK = Regex("""composable<(\w+)>\s*\(\s*deepLinks""")

        /**
         * La entrada al panel desde la barra superior del inicio: `navigate(Stats())`, **sin argumentos**.
         *
         * Nombrar `onOpenStats` no basta para atarla a esa entrada: `composable<Adjustment>` escribe ese
         * mismo parámetro para su «Ver detalle», así que una regex que solo mirara el nombre seguiría
         * pasando con la entrada del inicio borrada. Lo que las distingue es **lo que piden**: el inicio
         * abre el panel (`Stats()`) y el resumen las sesiones de esa sesión (`Stats(openSessions = true)`).
         */
        val HOME_TO_STATS = Regex("""onOpenStats\s*=\s*\{[^}]*navigate\s*\(\s*Stats\s*\(\s*\)\s*\)""")

        /**
         * La entrada a Experimentos desde el inicio: `navigate(Experiments)`, el destino de primer nivel
         * de docs/02 §4. Es la única entrada, y es la que hace que se pueda abrir **cuando quieras** en
         * vez de colgando de otra pantalla.
         */
        val HOME_TO_EXPERIMENTS = Regex("""onOpenExperiments\s*=\s*\{[^}]*navigate\s*\(\s*Experiments\s*\)""")

        /** La entrada a la fuerza desde el inicio (G764): `onOpenStrength` lleva a `navigate(Strength)`. */
        val HOME_TO_STRENGTH = Regex("""onOpenStrength\s*=\s*\{[^}]*navigate\s*\(\s*Strength\b""")

        /**
         * La entrada al cuestionario del libro **desde la ficha**: `onOpenBookQuiz` dentro del bloque
         * `composable<TextDetail>`, sin pasar al destino siguiente, por la referencia `navController::openBookQuiz`
         * (G660) o desde una lambda que la llama.
         *
         * El nombre solo no basta: `composable<Reader>` escribe ese mismo parámetro para la oferta del final del
         * libro, que existe solo al acabarlo, y `composable<Library>` para la ficha al lado de la tableta, que en el
         * móvil no está. Lo que las distingue es **dónde están**, así que el recorrido desde `composable<TextDetail>`
         * no puede cruzar otro `composable<`.
         */
        val TEXT_DETAIL_TO_BOOK_QUIZ = Regex(
            """$IN_TEXT_DETAIL$BOOK_QUIZ_ARGUMENT(?:navController::$FROM_DETAIL\b|\{[^}]*\b$FROM_DETAIL\s*\()""",
        )

        /**
         * La línea de la entrada de la ficha, con lo que la precede en su bloque en el grupo 1: borrarla es sustituir
         * todo por ese grupo. Solo la usa [sinLaEntradaDeLaFichaElCuestionarioSigueAlcanzablePeroEstoLoVe].
         */
        val DETAIL_BOOK_QUIZ_ENTRY = Regex("""($IN_TEXT_DETAIL)$BOOK_QUIZ_ARGUMENT[^\n]*\n""")

        /** Desde `composable<TextDetail>` hasta lo que siga, sin cruzar el `composable<` del destino siguiente. */
        const val IN_TEXT_DETAIL = """composable<TextDetail>(?:(?!composable<)[\s\S])*?"""

        const val BOOK_QUIZ_ARGUMENT = """onOpenBookQuiz\s*=\s*"""

        /** El comienzo de una entrada al cuestionario del libro, hasta su llave de apertura incluida. */
        val BOOK_QUIZ_LAMBDA = Regex("""$BOOK_QUIZ_ARGUMENT\{""")

        /** La opción que impide apilar un segundo `BookQuiz` encima del primero. */
        val SINGLE_TOP = Regex("""launchSingleTop\s*=\s*true""")

        /** Lo que distingue la entrada del resumen de la tanda: sustituye al lector. */
        const val READER_POP_UP = "popUpTo<Reader>"

        /** La entrada al cuestionario desde el lector en páginas (fase 11), que lo abre encima. */
        const val OVER_PAGES = "openQuizOverPages"

        /** La entrada al cuestionario desde las dos fichas (G660), que lo abre encima. */
        const val FROM_DETAIL = "openBookQuiz"

        val BOOK_QUIZ_NAVIGATE = Regex("""navigate\s*\(\s*BookQuiz\s*\(""")

        /**
         * «Leer en páginas» **desde la ficha**: `onReadInPages` llama a `readInPages` dentro del bloque
         * `composable<TextDetail>`, por referencia o desde una lambda, sin pasar al destino siguiente.
         */
        val TEXT_DETAIL_TO_PAGES =
            Regex("""$IN_TEXT_DETAIL$PAGES_ARGUMENT(?:navController::readInPages\b|\{[^}]*\breadInPages\s*\()""")

        /** La línea de la entrada en la ficha, entera: borrarla es quitar la entrada. */
        val DETAIL_PAGES_ENTRY = Regex("""$PAGES_ARGUMENT[^\n]*\n""")

        const val PAGES_ARGUMENT = """\bonReadInPages\s*=\s*"""

        /** Tras revisar un fichero importado, la ficha del texto (`showImportedText`, en LectioNavHost.kt; G902). */
        val IMPORT_TO_DETAIL = Regex("""onSaved\s*=\s*\{[^}]*\bshowImportedText\s*\(""")

        /** Tras guardar un texto pegado, la ficha del texto (`showPastedText`, en LectioNavHost.kt; G902). */
        val PASTE_TO_DETAIL = Regex("""onSaved\s*=\s*\{[^}]*\bshowPastedText\s*\(""")

        /**
         * Los registrados a los que hoy no llega nadie, con su motivo. **Hoy está vacía**, y no por
         * casualidad: que la guarda seguiría cazando un huérfano lo comprueban
         * [laGuardaCazaUnDestinoAlQueNadieNavega] y [laGuardaCazaLaListaDeExperimentosSinSuEntrada], no
         * esta lista.
         *
         * **Estar en esta lista no es estar bien.** Los dos que estuvieron lo dicen: `Stats` era un
         * defecto abierto desde la fase 3 (G293) —el módulo existía, el destino estaba registrado y la app
         * no tenía por dónde abrirlo— y la fase 7 le dio el «Ver detalle» de docs/07 §7.4; `Experiments`
         * llevaba declarado desde la fase 0 y registrado sobre una pantalla vacía, y la fase 8 le dio su
         * módulo y su entrada en el inicio.
         */
        val UNREACHABLE: Map<String, String> = emptyMap()
    }
}
