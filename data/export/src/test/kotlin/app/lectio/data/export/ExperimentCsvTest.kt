package app.lectio.data.export

import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TransferTestRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

/**
 * Los tres ficheros de la fase 8 en el paquete de investigación (docs/03 §5): `experiments.csv`,
 * `slots.csv` y `transfers.csv`.
 *
 * Lo que se vigila es lo que hace analizable un experimento **fuera de la app**, y son tres cosas:
 * que la predicción viaje en sus cuatro columnas y no en prosa —sin eso no se puede comprobar ningún
 * veredicto (docs/08 §3.2)—, que ninguna de las tres tablas lleve un WPM sin su comprensión al lado
 * (regla 2), y que las columnas nulables sigan distinguiendo «no había» de «no se cumplió»: un
 * `matched` vacío no es un `0`, y confundirlos cambia la conclusión.
 */
class ExperimentCsvTest : StringSpec({

    val contexto = ExportContext(
        exportedAt = "2026-10-01T18:00:00Z",
        exportedAtMillis = 1_791_000_000_000L,
        lectioSchemaVersion = 10,
        timingSchemaVersion = 1,
        appVersionCode = 42,
        strengthSchemaVersion = 1,
    )

    val prediccion = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = 20.0,
    )

    val experimento = ExperimentRunRecord(
        id = "exp-1",
        templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
        name = "¿Me sirve el RSVP?",
        hypothesis = "Creo que a 400 WPM entenderé «casi» lo mismo y que cansará más.",
        prediction = prediccion,
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name),
        plannedSessionsPerArm = 12,
        textAssignmentSeed = 4_242_424_242L,
        genre = TextGenre.DIVULGACION,
        targetWpm = 400,
        chunkWordsPerFixation = null,
        deviceModel = "Pixel 8",
        appVersionCode = 42,
        startedAt = Instant.parse("2026-10-01T09:00:00Z"),
        endedAt = null,
        conclusion = null,
    )

    val plaza = ExperimentSlotRecord(
        id = "slot-0",
        runId = "exp-1",
        sessionIndex = 0,
        arm = ReadingMode.RSVP.name,
        textId = "div-002",
        segmentId = "div-002-1",
        sessionId = null,
    )

    val prueba = TransferTestRecord(
        id = "tt-1",
        sessionId = "s-9",
        stepIndex = 3,
        probe = 2,
        textId = "nar-004",
        segmentId = "nar-004-1",
        referenceSegmentId = "nar-005-1",
        difficultyDelta = 0.02,
        lengthRatio = 1.1,
        matched = true,
    )

    /** La celda de una columna **por su nombre**: leer por posición es lo que aquí no se puede hacer. */
    fun cell(
        header: List<String>,
        row: List<String>,
        column: String,
    ): String = row[header.indexOf(column)]

    "la predicción viaja en sus cuatro columnas, y ninguna de ellas es prosa" {
        // Es la razón de ser del fichero: el informe tiene que decir «se cumple» o «no se cumple», y
        // para comprobar ese veredicto fuera de la app hacen falta las cuatro piezas por separado.
        val fila = ExperimentCsv.row(experimento)

        withClue("las cuatro, con estos nombres y sin una quinta redactada (docs/09 G309)") {
            ExperimentCsv.HEADER.filter { it.startsWith("pred_") } shouldBe listOf(
                "pred_metric",
                "pred_direction",
                "pred_favored_arm",
                "pred_minimum_difference",
            )
        }
        cell(ExperimentCsv.HEADER, fila, "pred_metric") shouldBe "EFFECTIVE_WPM"
        cell(ExperimentCsv.HEADER, fila, "pred_direction") shouldBe "NO_DIFFERENCE"
        withClue("la diferencia mínima no sobra en una predicción negativa: es lo que la hace comprobable") {
            cell(ExperimentCsv.HEADER, fila, "pred_minimum_difference") shouldBe "20.000"
        }
        withClue("y «sin diferencia» no favorece a ningún brazo, así que la celda va vacía") {
            cell(ExperimentCsv.HEADER, fila, "pred_favored_arm") shouldBe ""
        }
    }

    "una predicción a favor de un brazo nombra uno de los dos que compiten" {
        // Con los brazos en columnas fijas, comprobar que el favorecido es uno de ellos no necesita
        // partir ninguna cadena, que es la razón de no meterlos en una sola celda.
        val favorece = experimento.copy(
            prediction = prediccion.copy(
                metric = ExperimentMetric.COMPREHENSION_RAW,
                direction = PredictionDirection.FAVORS_ARM,
                favoredArm = ReadingMode.CONVENTIONAL.name,
                minimumDifference = 0.05,
            ),
        )

        val fila = ExperimentCsv.row(favorece)
        val brazos = listOf(
            cell(ExperimentCsv.HEADER, fila, "arm_0"),
            cell(ExperimentCsv.HEADER, fila, "arm_1"),
        )

        brazos shouldBe listOf("RSVP", "CONVENTIONAL")
        (cell(ExperimentCsv.HEADER, fila, "pred_favored_arm") in brazos) shouldBe true
        withClue("la comprensión bruta va en 0..1 y no en puntos porcentuales (docs/10 §76b)") {
            cell(ExperimentCsv.HEADER, fila, "pred_minimum_difference") shouldBe "0.050"
        }
    }

    "un experimento en curso deja ended_at vacío, y eso no es un centinela" {
        // Como mucho hay uno así (docs/03 §2.9). Un cero o un «UNKNOWN» ahí haría que una fila en
        // curso se contara como cerrada en cualquier análisis que filtre por fecha de cierre.
        val enCurso = ExperimentCsv.row(experimento)

        cell(ExperimentCsv.HEADER, enCurso, "ended_at") shouldBe ""
        withClue("y la conclusión vacía es «el lector no la ha escrito»: la app no declara ganador") {
            cell(ExperimentCsv.HEADER, enCurso, "conclusion") shouldBe ""
        }

        val cerrado = ExperimentCsv.row(
            experimento.copy(
                endedAt = Instant.parse("2026-11-15T20:30:00Z"),
                conclusion = "No noto diferencia; me quedo con el modo 1.",
            ),
        )

        cell(ExperimentCsv.HEADER, cerrado, "ended_at") shouldBe "2026-11-15T20:30:00Z"
    }

    "ninguno de los tres ficheros lleva un WPM de resultado ni una comprensión" {
        // La regla 2 se cumple aquí por la vía limpia: no se lleva ninguna de las dos columnas en vez
        // de llevar una sola. `target_wpm` es un WPM **pedido**, y ese se puede mirar solo
        // (docs/10 §179a); el resultado de una prueba de transferencia es el de su paso, en steps.csv.
        val resultados = listOf("achieved_wpm", "effective_wpm", "nominal_wpm")

        ExperimentCsv.HEADER.none { it in resultados } shouldBe true
        ExperimentCsv.HEADER.none { it.contains("comprehension") } shouldBe true
        withClue("y en las plazas y en las pruebas no hay ni un número de resultado") {
            val columnas = SlotCsv.HEADER + TransferCsv.HEADER
            columnas.none { it.contains("wpm") || it.contains("comprehension") } shouldBe true
        }
        withClue("el WPM pedido sí está, que es lo que define la condición del experimento") {
            ExperimentCsv.HEADER.contains("target_wpm") shouldBe true
        }
    }

    "una hipótesis con comas y comillas se entrecomilla y no desplaza ninguna columna" {
        // La hipótesis la escribe el lector en sus palabras: lleva comas, comillas latinas y rayas.
        val fichero = ExperimentCsv.file(
            listOf(experimento.copy(hypothesis = "Leeré más rápido, \"creo\", sin perder nada")),
        )
        val lineas = fichero.trimEnd('\n').lines()

        lineas.first() shouldBe ExperimentCsv.HEADER.joinToString(",")
        lineas[1] shouldContain "\"Leeré más rápido, \"\"creo\"\", sin perder nada\""
    }

    "un experimento con más brazos de los que caben falla la exportación en vez de perder uno" {
        // El mismo trato que un ítem con seis opciones en questions.csv: vale más una exportación que
        // no sale que una que pierde un brazo sin avisar.
        val tresBrazos = experimento.copy(arms = experimento.arms + ReadingMode.CHUNKED.name)

        val error = shouldThrow<IllegalArgumentException> { ExperimentCsv.row(tresBrazos) }

        error.message.orEmpty() shouldContain "se perderían sin avisar"
        withClue("y con un solo brazo, arm_count distingue «uno» de «el segundo no se escribió»") {
            val fila = ExperimentCsv.row(experimento.copy(arms = listOf(ReadingMode.CONVENTIONAL.name)))
            cell(ExperimentCsv.HEADER, fila, "arm_count") shouldBe "1"
            cell(ExperimentCsv.HEADER, fila, "arm_1") shouldBe ""
        }
    }

    "el orden del contrapeso se lee en slots.csv, y una plaza sin cumplir deja session_id vacío" {
        // Es la mitad del reparto que este fichero comprueba solo (docs/08 §3.1): `arm` ordenado por
        // `session_index`. La otra mitad, el emparejamiento por dificultad, hay que cruzarla.
        val filas = listOf(
            plaza,
            plaza.copy(
                id = "slot-1",
                sessionIndex = 1,
                arm = ReadingMode.CONVENTIONAL.name,
                textId = "div-003",
                segmentId = "div-003-1",
                sessionId = "s-1",
            ),
        ).map { SlotCsv.row(it) }

        filas.map { cell(SlotCsv.HEADER, it, "session_index") } shouldBe listOf("0", "1")
        filas.map { cell(SlotCsv.HEADER, it, "arm") } shouldBe listOf("RSVP", "CONVENTIONAL")
        withClue("vacío es «sin cumplir», y entonces su trozo sigue reservado (docs/06 §1)") {
            cell(SlotCsv.HEADER, filas[0], "session_id") shouldBe ""
        }
        withClue("y la cumplida conserva su sesión, aunque esa sesión no esté en esta base") {
            cell(SlotCsv.HEADER, filas[1], "session_id") shouldBe "s-1"
        }
    }

    "matched distingue vacío de 0: «no había con qué equiparar» no es «no cumplió»" {
        // Es la columna por la que el paquete entero admite celdas vacías. Vacío es la primera prueba
        // de ese número; un 0 es la equiparación que se intentó y no cumplió las tolerancias de aquel
        // día, que no invalida nada pero debilita la comparación (docs/08 §4.2).
        val primera = prueba.copy(
            id = "tt-0",
            referenceSegmentId = null,
            difficultyDelta = null,
            lengthRatio = null,
            matched = null,
        )

        cell(TransferCsv.HEADER, TransferCsv.row(primera), "matched") shouldBe ""
        cell(TransferCsv.HEADER, TransferCsv.row(prueba.copy(matched = false)), "matched") shouldBe "0"
        cell(TransferCsv.HEADER, TransferCsv.row(prueba), "matched") shouldBe "1"
        withClue("y sin referencia no hay delta ni razón de longitudes: vacíos, nunca ceros") {
            val fila = TransferCsv.row(primera)
            cell(TransferCsv.HEADER, fila, "reference_segment_id") shouldBe ""
            cell(TransferCsv.HEADER, fila, "difficulty_delta") shouldBe ""
            cell(TransferCsv.HEADER, fila, "length_ratio") shouldBe ""
        }
    }

    "la diferencia de dificultad conserva su signo y su punto decimal" {
        // El signo es el dato: positivo significa que esta prueba era más difícil que la anterior de
        // su número. Y el punto, porque con el móvil en español la coma partiría la fila en dos.
        val masFacil = TransferCsv.row(prueba.copy(difficultyDelta = -0.03, lengthRatio = 0.95))

        cell(TransferCsv.HEADER, masFacil, "difficulty_delta") shouldBe "-0.030"
        cell(TransferCsv.HEADER, masFacil, "length_ratio") shouldBe "0.950"
        cell(TransferCsv.HEADER, TransferCsv.row(prueba), "difficulty_delta") shouldBe "0.020"
    }

    "los tres viajan en el paquete, y su cabecera es la única que existe" {
        // El schema.json sale de TABLES y TABLES de estas tres cabeceras: escribirlas dos veces es
        // como se desincroniza un esquema de sus ficheros (docs/09 G265).
        val datos = ExportData(
            experiments = listOf(experimento),
            experimentSlots = listOf(plaza),
            transfers = listOf(prueba),
        )
        val ficheros = ResearchBundleWriter.entries(datos, contexto).associate { it.name to it.content }

        listOf(
            "experiments.csv" to ExperimentCsv.HEADER,
            "slots.csv" to SlotCsv.HEADER,
            "transfers.csv" to TransferCsv.HEADER,
        ).forEach { (nombre, cabecera) ->
            withClue(nombre) {
                ResearchBundleWriter.TABLES[nombre] shouldBe cabecera
                ficheros.getValue(nombre).lineSequence().first() shouldBe cabecera.joinToString(",")
                withClue("y la fila que se le pasó, una sola") {
                    ficheros.getValue(nombre).trimEnd('\n').lines().size shouldBe 2
                }
            }
        }
    }

    "sin experimentos los tres viajan con su cabecera y sin filas" {
        // Hoy es el caso real: la tabla existe desde la v10 y ninguna pantalla preregistra todavía.
        // Un fichero ausente se leería como «esta versión no exportaba eso», que ya no es verdad.
        val ficheros = ResearchBundleWriter.entries(ExportData(), contexto).associate { it.name to it.content }

        ficheros.getValue("experiments.csv") shouldBe ExperimentCsv.HEADER.joinToString(",") + "\n"
        ficheros.getValue("slots.csv") shouldBe SlotCsv.HEADER.joinToString(",") + "\n"
        ficheros.getValue("transfers.csv") shouldBe TransferCsv.HEADER.joinToString(",") + "\n"
    }

    "las columnas de los tres llevan nombres de máquina y no se repiten" {
        listOf(ExperimentCsv.HEADER, SlotCsv.HEADER, TransferCsv.HEADER).forEach { cabecera ->
            cabecera.distinct().size shouldBe cabecera.size
            cabecera.forEach { it shouldBe it.lowercase().replace(" ", "_") }
        }
    }

    "el diccionario dice qué no se puede deducir de los tres ficheros" {
        // Un CSV de veintidós columnas es inútil dentro de seis meses: lo que no está en el README no
        // está en ningún sitio, porque el paquete no trae la tabla de trozos ni los resultados.
        val readme = VariableDictionary.readme("2026-10-01T18:00:00Z", 10, 1, 42, 1)

        withClue("que la predicción estructurada es lo que permite comprobar el veredicto") {
            readme shouldContain "pred_minimum_difference"
        }
        withClue("que el emparejamiento por dificultad hay que cruzarlo con las sesiones") {
            readme shouldContain "plazas todavía sin leer"
        }
        withClue("y que un matched vacío no es un 0") {
            readme shouldContain "no había con qué equiparar"
        }
        withClue("y ya no dice que experiments.csv no viaje, porque viaja") {
            readme shouldNotContain "los experimentos llegan con la fase 8"
        }
    }
})
