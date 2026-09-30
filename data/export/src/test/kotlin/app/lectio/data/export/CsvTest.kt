package app.lectio.data.export

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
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

    "sessions.csv y steps.csv acaban en continued_to_end y sitting_id, sin mover nada de lo que había" {
        // Las dos de la v11 van AL FINAL: un script que lee por posición no se entera. Y las que había
        // siguen donde estaban: la primera y la penúltima de antes no se mueven.
        SessionCsv.HEADER.takeLast(2) shouldBe listOf("continued_to_end", "sitting_id")
        StepCsv.HEADER.takeLast(2) shouldBe listOf("continued_to_end", "sitting_id")
        SessionCsv.HEADER.first() shouldBe "session_id"
        SessionCsv.HEADER[SessionCsv.HEADER.size - 3] shouldBe "experiment_arm"
        StepCsv.HEADER[StepCsv.HEADER.size - 3] shouldBe "accuracy"
    }

    "un trozo leído de corrido sale con su 1 y su tanda; una fila anterior a la v11, con 0 y vacío" {
        // El 0 de una fila de la v10 no es un valor por defecto: es la regla de entonces, que no dejaba
        // a ninguna continuación terminar su trozo. Y la tanda vacía es «no la abrió una tanda».
        val deCorrido = sesion().copy(completed = false, continuedToEnd = true, sittingId = "tanda-1")
        val deAntes = sesion()

        SessionCsv.row(deCorrido).takeLast(2) shouldBe listOf("1", "tanda-1")
        SessionCsv.row(deAntes).takeLast(2) shouldBe listOf("0", "")
        withClue("y el paso, que es su espejo, igual") {
            val paso = SessionStepRecord.mirrorOf(deCorrido)
            StepCsv.row(paso).takeLast(2) shouldBe listOf("1", "tanda-1")
            StepCsv.row(SessionStepRecord.mirrorOf(deAntes)).takeLast(2) shouldBe listOf("0", "")
        }
        withClue("las filas caben en su cabecera: si no, Csv.file lo rechazaría") {
            SessionCsv.file(listOf(deCorrido, deAntes)).lines().first() shouldBe SessionCsv.HEADER.joinToString(",")
            StepCsv.file(listOf(SessionStepRecord.mirrorOf(deCorrido))).lines().size shouldBe 3
        }
    }

    "el diccionario explica las dos columnas de la lectura de corrido y qué es un trozo leído" {
        // Sin él, `continued_to_end = 0` en una fila vieja se leería como «no llegó al final», y contar
        // filas de sessions.csv daría una sesión de entrenamiento por trozo.
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42)

        readme shouldContain "continued_to_end"
        readme shouldContain "sitting_id"
        readme shouldContain "`completed = 1` o `continued_to_end = 1`"
        withClue("y que una tanda cuenta como una sola sesión de entrenamiento") {
            readme shouldContain "no cuenta sesiones de entrenamiento"
        }
    }

    "el diccionario dice que sitting_id vacío es «no la abrió una tanda», y no «no se leyó encadenada»" {
        // Una sesión retomada al empezar la tanda conserva su sitting_id, vacío o de otra tanda, aunque se lea
        // encadenada con las siguientes (decisiones de la oleada 5): definir el vacío como «no se leyó
        // encadenada» haría decir al paquete lo contrario de lo que pasó con esa fila (R6).
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42)

        readme shouldContain "vacío es «no la abrió una tanda»"
        readme shouldNotContain "Vacío es «no se leyó encadenada»"
        withClue("y la retomada se nombra: conserva el que tenía") {
            readme shouldContain "conserva el que tenía, vacío o el de otra tanda"
        }
    }

    "el diccionario dice que el cuestionario del libro no es una medida, y lo que no hay que confundir" {
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42)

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

    "el diccionario nombra cada fichero del paquete en su tabla de ficheros" {
        // La tabla del final es lo que se lee para saber cómo se une cada fichero con los demás. Un
        // fichero nuevo que no esté ahí viaja sin decir qué es.
        val readme = VariableDictionary.readme("2026-09-30T18:00:00Z", 11, 1, 42)

        ResearchBundleWriter.TABLES.keys.forEach { fichero ->
            withClue(fichero) { readme shouldContain "| `$fichero` |" }
        }
    }

    "el diccionario no afirma ninguna de las ocho frases prohibidas" {
        // Este texto NO pasa por ForbiddenClaimsTest, que solo recorre los strings.xml y el corpus:
        // una afirmación de más aquí no la vería nadie. Por eso el barrido va en su propio test.
        val readme = VariableDictionary.readme("2026-09-24T18:00:00Z", 8, 1, 42).lowercase()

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
        val readme = VariableDictionary.readme("2026-09-24T18:00:00Z", 8, 1, 42)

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
        val readme = VariableDictionary.readme("2026-09-24T18:00:00Z", 9, 1, 42)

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
