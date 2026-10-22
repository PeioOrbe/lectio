package app.lectio.data.export

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ComfortRules
import app.lectio.domain.TRAINING_SESSION_ORIGINS
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Duration
import java.time.Instant
import java.util.Locale

/**
 * El CSV del paquete de investigación (docs/03 §5).
 *
 * Lo que se vigila aquí son las tres formas de mentir de un fichero de datos: escribir un cero donde
 * no hubo medida, partir una fila por culpa de la coma decimal, y desplazar las columnas.
 */
class CsvTest : StringSpec({

    "una celda con coma, comillas o salto de línea se entrecomilla y las comillas se duplican" {
        // No es formalidad: los títulos de los textos importados y los enunciados llevan comas,
        // comillas latinas y rayas de diálogo (docs/05).
        Csv.cell("Las mareas") shouldBe "Las mareas"
        Csv.cell("Mareas, y su ritmo") shouldBe "\"Mareas, y su ritmo\""
        Csv.cell("Dijo \"vale\" y se fue") shouldBe "\"Dijo \"\"vale\"\" y se fue\""
        Csv.cell("dos\nlíneas") shouldBe "\"dos\nlíneas\""
        withClue("las comillas latinas y la raya no son especiales para CSV") {
            Csv.cell("—Ya voy —dijo «él»") shouldBe "—Ya voy —dijo «él»"
        }
    }

    "un número vacío deja la celda vacía y NUNCA escribe un cero" {
        // La diferencia entre «no se midió» y «se falló todo» es la que este proyecto no puede
        // equivocar (docs/00 P1), y en un análisis es todo.
        val sinMedir = CsvRow().number(null).build()
        val ceroDeVerdad = CsvRow().number(0.0).build()

        sinMedir shouldBe listOf("")
        ceroDeVerdad shouldBe listOf("0.000")
        withClue("y lo mismo con los enteros, los textos y las banderas") {
            CsvRow().int(null).long(null).text(null).flag(null).build() shouldBe listOf("", "", "", "")
        }
        withClue("una bandera nula no es un 0: «no se registró» no es «se comprobó y estaba apagado»") {
            CsvRow().flag(false).build() shouldBe listOf("0")
        }
    }

    "los decimales llevan punto aunque el móvil esté en español" {
        // Con el móvil en español, String.format("%.3f", 0.85) da «0,85» y parte la columna en dos.
        val antes = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("es-ES"))

            val fila = CsvRow().number(0.85).number(216.4, decimals = 1).build()

            fila shouldBe listOf("0.850", "216.4")
            withClue("y por tanto la fila no gana separadores de más") {
                Csv.row(fila) shouldBe "0.850,216.4"
                Csv.row(fila).shouldNotContain("\"")
            }
        } finally {
            Locale.setDefault(antes)
        }
    }

    "una fila que no case con su cabecera no se escribe: desplazaría todas las columnas" {
        val cabecera = listOf("a", "b", "c")

        val error = shouldThrow<IllegalArgumentException> {
            Csv.file(cabecera, listOf(listOf("1", "2", "3"), listOf("1", "2")))
        }

        error.message.orEmpty() shouldContain "la fila 1"
    }

    "el fichero lleva su cabecera primero y acaba en salto de línea" {
        val salida = Csv.file(listOf("id", "wpm"), listOf(listOf("s1", "420"), listOf("s2", "")))

        salida shouldBe "id,wpm\ns1,420\ns2,\n"
    }

    "las columnas de sessions.csv no se repiten y llevan nombres de máquina" {
        // El orden es contrato: un script que lee por posición se rompería en silencio. Lo que se
        // puede comprobar aquí es que no haya dos iguales y que nadie meta un espacio o una mayúscula.
        SessionCsv.HEADER.distinct().size shouldBe SessionCsv.HEADER.size
        SessionCsv.HEADER.forEach { it shouldBe it.lowercase().replace(" ", "_") }
        withClue("y lo mismo en cada fichero del paquete, también los de la v11") {
            ResearchBundleWriter.TABLES.forEach { (fichero, cabecera) ->
                withClue(fichero) {
                    cabecera.distinct().size shouldBe cabecera.size
                    cabecera.forEach { it shouldBe it.lowercase().replace(" ", "_") }
                }
            }
        }
    }

    "sessions.csv y steps.csv acaban en el bloque cfg_*, detrás de las dos de la v11 y de read_in_pages_before" {
        // Las columnas nuevas entran delante del bloque cfg_*, que va siempre al final (ResearchBundleTest:
        // el orden es contrato y se lee por posición). Se fija la secuencia del final entera, y que lo de antes
        // no se haya movido. La de la v12 (G676) va detrás de las dos de la v11.
        val cola = listOf("continued_to_end", "sitting_id", "read_in_pages_before") + ConfigCsv.HEADER
        SessionCsv.HEADER.takeLast(cola.size) shouldBe cola
        StepCsv.HEADER.takeLast(cola.size) shouldBe cola
        SessionCsv.HEADER.first() shouldBe "session_id"
        SessionCsv.HEADER[SessionCsv.HEADER.size - cola.size - 1] shouldBe "experiment_arm"
        StepCsv.HEADER[StepCsv.HEADER.size - cola.size - 1] shouldBe "accuracy"
        withClue("y el bloque es el mismo y en el mismo orden en los dos: quien lea los dos ficheros") {
            SessionCsv.HEADER.takeLast(ConfigCsv.HEADER.size + 1) shouldBe
                StepCsv.HEADER.takeLast(ConfigCsv.HEADER.size + 1)
        }
    }

    "la lectura en dos columnas se separa de la condición de control, que es para lo que están las cfg_*" {
        // El defecto que trajo estas columnas: el texto continuo en dos columnas (docs/10 §119c) se
        // guarda con el modo de la condición de control y lo único que los distingue es su
        // configuración congelada. Sin cfg_column_count, una media del modo 1 calculada fuera de la
        // app mezcla dos condiciones que la app sí separa (readsInColumns, :domain).
        val prefs = UserPreferences()
        val control = sesion().copy(
            mode = ReadingMode.CONVENTIONAL,
            config = SessionConfigSnapshot.of(prefs, lexiconId = "lex-1", orpAbSeed = null).copy(columnCount = 1),
        )
        val enColumnas = control.copy(
            config = control.config.copy(columnCount = 2),
        )

        val columna = SessionCsv.HEADER.indexOf("cfg_column_count")
        columna shouldBeGreaterThan -1
        SessionCsv.row(control, false)[columna] shouldBe "1"
        SessionCsv.row(enColumnas, false)[columna] shouldBe "2"
        withClue("y el modo, que es por lo que se agruparía sin esta columna, es el mismo en las dos") {
            val modo = SessionCsv.HEADER.indexOf("mode")
            SessionCsv.row(control, false)[modo] shouldBe SessionCsv.row(enColumnas, false)[modo]
        }
    }

    "las cfg_* de un paso son las suyas y no las de la sesión: para eso está steps.csv" {
        // Una sesión con plan cambia de condición de un paso al siguiente —el par con y sin ORP, el
        // paso de grupos, el de las fijaciones—. Si el paso exportara la configuración de la sesión,
        // steps.csv no serviría para lo que su KDoc dice que sirve.
        val sesion = sesion()
        val paso = SessionStepRecord.mirrorOf(sesion).copy(
            config = sesion.config.copy(wordsPerFixation = 3, guideLevel = 2),
        )

        val grupos = StepCsv.HEADER.indexOf("cfg_words_per_fixation")
        val guia = StepCsv.HEADER.indexOf("cfg_guide_level")
        StepCsv.row(paso, false)[grupos] shouldBe "3"
        StepCsv.row(paso, false)[guia] shouldBe "2"
        withClue("la sesión sigue diciendo la suya, que es otra") {
            SessionCsv.row(sesion, false)[SessionCsv.HEADER.indexOf("cfg_words_per_fixation")] shouldBe
                sesion.config.wordsPerFixation.toString()
        }
    }

    "el desplazamiento continuo va en el bloque cfg_*, junto a las columnas: 1, 0, y vacío si no se registró" {
        // v13. Dos lecturas en páginas con el mismo modo y el mismo nominal_wpm —el 0 de una lectura sin
        // velocidad pedida—, una pasando página y otra desplazando el texto, no son la misma lectura, y nada
        // más en el paquete lo dice. Una fila anterior a la v13 no lo registró: vacío, que no es el 0 de una
        // que pasó página (docs/00 P1).
        val base = sesion().copy(mode = ReadingMode.COMFORT, nominalWpm = 0)
        val desplazada = base.copy(config = base.config.copy(continuousScroll = true))
        val enPaginas = base.copy(config = base.config.copy(continuousScroll = false))
        val deAntes = base.copy(config = base.config.copy(continuousScroll = null))

        val c = SessionCsv.HEADER.indexOf("cfg_continuous_scroll")
        c shouldBe SessionCsv.HEADER.indexOf("cfg_column_count") + 1
        SessionCsv.row(desplazada, false)[c] shouldBe "1"
        SessionCsv.row(enPaginas, false)[c] shouldBe "0"
        SessionCsv.row(deAntes, false)[c] shouldBe ""
        withClue("y en steps.csv, el del paso, en la misma posición del bloque") {
            val paso = SessionStepRecord.mirrorOf(desplazada)
            val enPaso = StepCsv.HEADER.indexOf("cfg_continuous_scroll")
            StepCsv.row(paso, false)[enPaso] shouldBe "1"
            StepCsv.row(paso.copy(config = paso.config.copy(continuousScroll = null)), false)[enPaso] shouldBe ""
        }
    }

    "una proporción de ORP que no se usó deja la celda vacía, nunca un cero" {
        // La regla de CsvRow.number en el bloque nuevo: sin estrategia proporcional no hay proporción
        // que mirar, y un 0 diría que el ancla estaba en el primer carácter (docs/00 P1).
        val base = sesion()
        val proporcional = base.copy(
            config = base.config.copy(orpStrategyId = "PROPORTIONAL", orpProportion = 0.35),
        )
        val geometrica = base.copy(
            config = base.config.copy(orpStrategyId = "GEOMETRIC", orpProportion = null),
        )

        val p = SessionCsv.HEADER.indexOf("cfg_orp_proportion")
        SessionCsv.row(proporcional, false)[p] shouldBe "0.350"
        SessionCsv.row(geometrica, false)[p] shouldBe ""
    }

    "el diccionario explica las cfg_* empezando por la que separa la lectura en columnas" {
        // Sin esa advertencia, las columnas están y nadie sabe que hay que filtrar por ellas: el
        // README es lo único que lo puede decir, porque el análisis se escribe fuera de la app.
        val readme = VariableDictionary.readme(
            exportedAt = "2026-09-30T10:00:00Z",
            lectioSchemaVersion = 11,
            timingSchemaVersion = 1,
            appVersionCode = 42,
            strengthSchemaVersion = 1,
        )

        readme shouldContain "cfg_column_count"
        readme shouldContain "no es la que enseña la app"
        withClue("y por qué las dos de la agrupación entran aunque parezcan parámetros (docs/09 G93)") {
            readme shouldContain "se recalcula desde estas dos"
        }
        withClue("y nombra cada columna del bloque, que es lo que hace útil un diccionario") {
            ConfigCsv.HEADER.forEach { withClue(it) { readme shouldContain it } }
        }
        withClue("y dice dónde está lo que NO viaja, en vez de callarlo") {
            readme shouldContain "La configuración congelada entera"
        }
    }

    "un trozo leído de corrido sale con su 1 y su tanda; una fila anterior a la v11, con 0 y vacío" {
        // El 0 de una fila de la v10 no es un valor por defecto: es la regla de entonces, que no dejaba
        // a ninguna continuación terminar su trozo. Y la tanda vacía es «no la abrió una tanda».
        val deCorrido = sesion().copy(completed = false, continuedToEnd = true, sittingId = "tanda-1")
        val deAntes = sesion()

        // Por nombre y no por el final de la fila: detrás va el bloque cfg_*, y la siguiente tanda de
        // columnas nuevas volvería a desplazarlo. Que estén al final lo fija su propio test.
        fun SessionRecord.v11() = SessionCsv.row(this, false).let { fila ->
            listOf("continued_to_end", "sitting_id").map { fila[SessionCsv.HEADER.indexOf(it)] }
        }

        fun SessionStepRecord.v11() = StepCsv.row(this, false).let { fila ->
            listOf("continued_to_end", "sitting_id").map { fila[StepCsv.HEADER.indexOf(it)] }
        }

        deCorrido.v11() shouldBe listOf("1", "tanda-1")
        deAntes.v11() shouldBe listOf("0", "")
        withClue("y el paso, que es su espejo, igual") {
            SessionStepRecord.mirrorOf(deCorrido).v11() shouldBe listOf("1", "tanda-1")
            SessionStepRecord.mirrorOf(deAntes).v11() shouldBe listOf("0", "")
        }
        withClue("las filas caben en su cabecera: si no, Csv.file lo rechazaría") {
            SessionCsv.file(listOf(deCorrido, deAntes), steps = emptyList(), blocks = emptyList())
                .lines().first() shouldBe SessionCsv.HEADER.joinToString(",")
            StepCsv.file(listOf(SessionStepRecord.mirrorOf(deCorrido)), blocks = emptyList())
                .lines().size shouldBe 3
        }
    }

    "el diccionario explica las dos columnas de la lectura de corrido y qué es un trozo leído" {
        // Sin él, `continued_to_end = 0` en una fila vieja se leería como «no llegó al final», y contar
        // filas de sessions.csv daría una sesión de entrenamiento por trozo.
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42, 1)

        readme shouldContain "continued_to_end"
        readme shouldContain "sitting_id"
        readme shouldContain "`completed = 1` o `continued_to_end = 1`"
        withClue("y que una tanda cuenta como una sola sesión de entrenamiento") {
            readme shouldContain "no cuenta sesiones de entrenamiento"
        }
        withClue("con la regla de la app (`isTraining`): sus orígenes, y sin las lecturas en páginas") {
            val prosa = readme.replace(Regex("\\s+"), " ")
            TRAINING_SESSION_ORIGINS.forEach { origin -> prosa shouldContain "`${origin.name}`" }
            prosa shouldContain "con `mode` distinto de `COMFORT`"
            prosa shouldContain "cerradas (`ended_at` no vacío)"
        }
    }

    "el diccionario dice que sitting_id vacío es «no la abrió una tanda», y no «no se leyó encadenada»" {
        // Una sesión retomada al empezar la tanda conserva su sitting_id, vacío o de otra tanda, aunque se lea
        // encadenada con las siguientes (decisiones de la oleada 5): definir el vacío como «no se leyó
        // encadenada» haría decir al paquete lo contrario de lo que pasó con esa fila (R6).
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42, 1)

        readme shouldContain "vacío es «no la abrió una tanda»"
        readme shouldNotContain "Vacío es «no se leyó encadenada»"
        withClue("y la retomada se nombra: conserva el que tenía") {
            readme shouldContain "conserva el que tenía, vacío o el de otra tanda"
        }
    }

    "el diccionario dice que el cuestionario del libro no es una medida, y lo que no hay que confundir" {
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42, 1)

        readme shouldContain "book_quizzes.csv"
        readme shouldContain "book_quiz_items.csv"
        readme shouldContain "(no es una medida)"
        withClue("en blanco no es sin corregir, y las respuestas están en el orden enseñado") {
            readme shouldContain "En blanco no es lo mismo que sin corregir"
            readme shouldContain "en el orden enseñado"
        }
        withClue("y que los resúmenes del modelo no viajan en el paquete") {
            readme shouldContain "Los resúmenes del modelo del PC"
        }
    }

    "el diccionario explica la lectura en páginas: siempre fuera del análisis, sin WPM pedido ni comprensión" {
        // Sin esto, una fila COMFORT se leería como una lectura del modo 1 más, y su achieved_wpm —con
        // relecturas y pausas dentro— entraría en una media que la app no calcula (G577, P1).
        val readme = VariableDictionary.readme("2026-10-16T18:00:00Z", 12, 1, 42, 1)

        readme shouldContain "## La lectura en páginas: `mode = COMFORT`"
        readme shouldContain "**`excluded_from_analysis` es siempre `1`.** Es la quinta causa de exclusión"
        readme shouldContain "**`nominal_wpm` es `0`**"
        readme shouldContain "**`comprehension` va vacía**"
        withClue("y la lista de causas del aviso 2 la nombra, que es donde se busca primero") {
            readme shouldContain "**leídas en páginas** (`mode = COMFORT`"
        }
        withClue("y también la sexta, la medida de un trozo ya empezado en páginas (G676), con su columna") {
            readme shouldContain "(`read_in_pages_before = 1`"
            readme shouldContain "### `read_in_pages_before`"
        }
    }

    "la sección de la lectura en páginas dice lo que hace el lector cómodo, con sus cifras de verdad" {
        // Hallazgo A23 de la revisión de la capa A: la sección no podía afirmar lo que el lector todavía no hacía.
        // La capa D lo hace, con sus tests en :domain (ComfortTrackerTest, ComfortSessionsTest): una sesión por tramo
        // de un trozo con su tanda (G580), el tiempo mínimo por página (G581), el tope de una visita (G621) y el
        // cronómetro sin segundo plano (G585). Aquí se vigila que el README diga esos hechos con las cifras de
        // `ComfortRules`, para que cambiar una no deje el paquete diciendo otra.
        val readme = VariableDictionary.readme("2026-10-16T18:00:00Z", 12, 1, 42, 1)
        val seccion = readme.substringAfter("## La lectura en páginas").substringBefore("\n## ")
        val prosa = seccion.replace(Regex("\\s+"), " ")

        withClue("las cifras son las de ComfortRules: si cambia una, este texto tiene que cambiar con ella") {
            ComfortRules().maxWpm shouldBe 1_000
            ComfortRules().visitCapNanos shouldBe Duration.ofMinutes(10).toNanos()
        }
        prosa shouldContain "a 1.000 palabras por minuto"
        prosa shouldContain "como mucho 10 minutos"
        prosa shouldContain "sin el segundo plano"
        withClue("una fila por tramo de un trozo, completa o continuada, y su tanda") {
            prosa shouldContain "Una fila es un tramo seguido de un solo trozo."
            prosa shouldContain "`continued_to_end = 1` si empezó más adelante"
            prosa shouldContain "`sitting_id` es la tanda del lector cómodo"
        }
        withClue("y nada de lo que el lector no hace: no hay ninguna lectura «que elijas»") {
            seccion shouldNotContain "que elijas"
        }
    }

    "el diccionario explica reread_in_pages y que la tarjeta de retención deja fuera esas sondas" {
        // G596, decisión del usuario: sin la columna explicada, quien replique la curva de retención fuera
        // de la app contaría como memoria de la lectura medida lo que es memoria de una relectura.
        val readme = VariableDictionary.readme("2026-10-16T18:00:00Z", 12, 1, 42, 1)

        readme shouldContain "### `reread_in_pages`"
        readme shouldContain "quédate con `reread_in_pages = 0`"
        readme shouldContain "Una sonda sin responder da"
        withClue("con la regla de `rereadInPages`: sus plazos, y que sin palabras guardadas no hay relectura") {
            val prosa = readme.replace(Regex("\\s+"), " ")
            prosa shouldContain "`scheduled_for` menos el plazo de su ventana"
            prosa shouldContain "con `words_presented > 0`"
            prosa shouldContain "no leyó ninguna palabra, y no la marca"
        }
    }

    "el diccionario explica el alcance del cuestionario y las marcas, que no son una medida" {
        val readme = VariableDictionary.readme("2026-10-16T18:00:00Z", 12, 1, 42, 1)

        withClue("el alcance de book_quizzes.csv y qué cuentan sus recuentos en cada uno") {
            readme shouldContain "**`scope` dice de qué es el cuestionario**"
            readme shouldContain "`chapter_segment_id`"
            readme shouldContain "**`chunks_read` y `chunk_count` son los del alcance**"
            withClue("G631: en uno de capítulo, si el libro estaba terminado y lo pendiente siguen siendo del libro") {
                readme shouldContain "**`book_finished` y `chunks_pending` son siempre del libro**"
                readme shouldContain "`selection_id = book_quiz_chapter_v1`"
            }
        }
        withClue("D17: uno CHAPTER es de lo leído de un capítulo, entero o no: la app lo crea con un trozo leído") {
            // el párrafo va partido en renglones: se lee como prosa, con los saltos y la sangría como un espacio
            val prose = readme.replace(Regex("\\s+"), " ")
            prose shouldNotContain "capítulo terminado de leer"
            prose shouldContain "`CHAPTER`, de lo leído de un capítulo —entero o no: `chunks_read` de `chunk_count`—"
            prose shouldContain "una fila `CHAPTER` no dice que el capítulo se terminara"
            prose shouldContain "y, solo si se leyeron todos, por el capítulo entero"
        }
        withClue("las marcas: offsets del cuerpo entero, no del trozo, y la nota vacía es «sin nota»") {
            readme shouldContain "## Marcadores y subrayados (no son una medida)"
            readme shouldContain "**Los offsets son del cuerpo entero del texto**"
            readme shouldContain "**`note` vacía es «sin nota».**"
        }
        withClue("la cita con el contrato de la entidad y del registro (A28): tal cual, sin recortar ni normalizar") {
            readme shouldContain "guardada tal cual: sin recortar ni normalizar"
        }
        withClue("y que restaurar una copia de antes devuelve lo quitado, porque no es una fusión (A3)") {
            readme shouldContain "restaurar un `lectio-full.json` hecho antes de quitarlo lo vuelve a poner"
        }
        withClue("y que la apariencia nueva de la página viaja solo en el volcado") {
            readme shouldContain "interlineado"
            readme shouldContain "animación del paso de página"
        }
    }

    "el diccionario nombra cada fichero del paquete en su tabla de ficheros" {
        // La tabla del final es lo que se lee para saber cómo se une cada fichero con los demás. Un
        // fichero nuevo que no esté ahí viaja sin decir qué es.
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42, 1)

        ResearchBundleWriter.TABLES.keys.forEach { fichero ->
            withClue(fichero) { readme shouldContain "| `$fichero` |" }
        }
    }

    "el diccionario no afirma ninguna de las ocho frases prohibidas" {
        // Este texto NO pasa por ForbiddenClaimsTest, que solo recorre los strings.xml y el corpus:
        // una afirmación de más aquí no la vería nadie. Por eso el barrido va en su propio test.
        val readme = VariableDictionary.readme("2026-09-24T18:00:00Z", 8, 1, 42, 1).lowercase()

        listOf(
            "palabras por minuto con plena comprensión",
            "amplía tu campo visual",
            "captura la página como una imagen",
            "es la posición óptima",
            "eliminar los movimientos oculares",
            "demostrado científicamente",
            "rsvp es más rápido",
        ).forEach { readme.shouldNotContain(it) }
    }

    "y dice las tres cosas que un análisis no puede reconstruir solo" {
        val readme = VariableDictionary.readme("2026-09-24T18:00:00Z", 8, 1, 42, 1)

        withClue("la advertencia de timingValid que docs/03 §5 exige") {
            readme shouldContain "timing_valid"
        }
        withClue("que una celda vacía no es un cero") {
            readme shouldContain "nunca un cero"
        }
        withClue("y que un WPM sin comprensión no es un resultado (regla 2)") {
            readme shouldContain "comprehension_measured"
        }
    }

    "una marca de cambio de dispositivo es una fila, con sus modelos en una sola celda" {
        // Una fila por marca y no por modelo: `detected_at` es la clave y lo que se cuenta al contar
        // cortes. Partirlas daría más líneas verticales de las que hubo (docs/10 §25d).
        val fila = DiscontinuityCsv.row(
            DeviceDiscontinuityRecord(
                detectedAt = Instant.parse("2026-03-01T10:00:00Z"),
                fromDeviceModels = listOf("Pixel 5", "Pixel 6"),
                toDeviceModel = "Pixel 8",
            ),
        )

        fila shouldBe listOf("2026-03-01T10:00:00Z", "Pixel 5|Pixel 6", "Pixel 8")
        withClue("y la celda no se entrecomilla, que es la razón de usar | y no la coma") {
            Csv.row(fila) shouldNotContain "\""
        }
    }

    "y el diccionario dice que un fichero de marcas vacío NO significa que la serie sea continua" {
        // Es la afirmación que P1 prohíbe hacer por omisión (docs/00): la tabla nació con la v9 y un
        // cambio de móvil hecho con el respaldo del sistema no deja marca.
        val readme = VariableDictionary.readme("2026-09-24T18:00:00Z", 9, 1, 42, 1)

        readme shouldContain "discontinuities.csv"
        readme shouldContain "no se registró"
    }
})

/** Una sesión libre de un texto, cerrada completa y sin comprensión: una fila de las de siempre. */
private fun sesion() = SessionRecord(
    id = "s1",
    profileId = "local",
    startedAt = Instant.parse("2026-09-24T17:00:00Z"),
    endedAt = Instant.parse("2026-09-24T17:10:00Z"),
    mode = ReadingMode.RSVP,
    textId = "t1",
    segmentId = "t1-k0",
    levelId = null,
    plannedBy = SessionOrigin.FREE,
    role = SessionRole.STANDARD.name,
    experimentRunId = null,
    experimentArm = null,
    textGenre = TextGenre.DIVULGACION,
    textDifficultyScore = 0.5,
    difficultyFormulaId = "d1",
    wordsPresented = 400,
    charsPresented = 2_000,
    syllablesPresented = 900,
    activeMillis = 60_000,
    nominalWpm = 400,
    nominalMillis = 60_000,
    achievedWpm = 400.0,
    comprehension = null,
    comprehensionCorrected = null,
    effectiveWpm = null,
    scoreFormulaId = "NONE",
    retentionImmediate = null,
    backtrackCount = 0,
    pauseCount = 0,
    speedAdjustCount = 0,
    completed = true,
    timingValid = true,
    extractionQualityLow = false,
    powerSaveActive = false,
    excludedFromAnalysis = false,
    timingJitterP95Nanos = 0,
    displayRefreshHz = 60f,
    deviceModel = "Pixel 8",
    appVersionCode = 42,
    config = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null),
)
