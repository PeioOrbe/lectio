package app.lectio.data.export

import app.lectio.core.model.DiscSpec
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDefinitions
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Los cinco ficheros de la fuerza en el paquete de investigación (fase 12): que cada fila case con su cabecera, que
 * un nulo sea una celda vacía y no un cero, que el inventario viaje entero en su celda JSON, que la cola de subida no
 * viaje, y que el diccionario mande quitar las sesiones del modo de prueba y cuente los totales como el panel.
 */
class StrengthCsvTest : StringSpec({

    val datos = FullExport.strength()

    /** Las celdas de la primera fila de datos de [csv], partidas como lo haría un lector de RFC 4180. */
    fun firstRow(csv: String): Map<String, String> {
        val lineas = csv.trimEnd('\n').split('\n')
        val cabecera = lineas.first().split(',')
        return cabecera.zip(parseCells(lineas[1])).toMap()
    }

    "cada fichero escribe una fila por registro, del ancho de su cabecera" {
        // `Csv.file` ya lanza si una fila no casa: escribir los cinco con datos de verdad es la prueba.
        StrengthSessionCsv.file(datos.sessions).lines().count { it.isNotEmpty() } shouldBe 2
        StrengthSetCsv.file(datos.sets).lines().count { it.isNotEmpty() } shouldBe 2
        StrengthRepCsv.file(datos.reps).lines().count { it.isNotEmpty() } shouldBe 2
        StrengthDoubtCsv.file(datos.doubts).lines().count { it.isNotEmpty() } shouldBe 2
        BodyWeightCsv.file(datos.bodyWeights).lines().count { it.isNotEmpty() } shouldBe 2
    }

    "un atributo que no se midió es una celda vacía, nunca un cero" {
        val rep = firstRow(StrengthRepCsv.file(datos.reps))
        withClue("bottom_reached es null en la rep de prueba: sin medir") { rep.getValue("bottom_reached") shouldBe "" }
        rep.getValue("top_reached") shouldBe "1"
        rep.getValue("range_of_motion_cm") shouldBe ""
        rep.getValue("mean_concentric_velocity_cm_per_s") shouldBe "41.500"
    }

    "lo detectado y lo final van en columnas distintas, con su origen" {
        val serie = firstRow(StrengthSetCsv.file(datos.sets))
        serie.getValue("detected_rep_count") shouldBe "6"
        serie.getValue("rep_count") shouldBe "5"
        serie.getValue("rep_count_origin") shouldBe "CORRECTED"
        val duda = firstRow(StrengthDoubtCsv.file(datos.doubts))
        duda.getValue("detected") shouldBe "6"
        duda.getValue("answer") shouldBe "5"
        duda.getValue("reask_of") shouldBe ""
    }

    "el inventario de discos viaja en una celda JSON, entero, como en la base" {
        val sesion = firstRow(StrengthSessionCsv.file(datos.sessions))
        val discos = Json.decodeFromString(ListSerializer(DiscSpec.serializer()), sesion.getValue("cfg_discs"))
        discos shouldBe datos.sessions.single().config.discs
    }

    "la cola de subida y el fichero del vídeo no son hechos del entrenamiento y no viajan" {
        listOf("upload_state", "upload_attempts", "upload_last_error", "upload_last_attempt_at", "video_file_name")
            .forEach { StrengthSessionCsv.HEADER shouldNotContain it }
    }

    "el paquete lleva los cinco ficheros, el schema.json la versión de strength.db y el README su sección" {
        val contexto = ExportContext(
            exportedAt = "2026-10-16T20:00:00Z",
            exportedAtMillis = 1_792_180_000_000L,
            lectioSchemaVersion = 11,
            timingSchemaVersion = 1,
            appVersionCode = 3,
            strengthSchemaVersion = 1,
        )
        val entradas = ResearchBundleWriter.entries(ExportData(strength = datos), contexto)
            .associate { it.name to it.content }

        listOf(
            "strength_sessions.csv",
            "strength_sets.csv",
            "strength_reps.csv",
            "strength_doubts.csv",
            "body_weights.csv",
        ).forEach { fichero -> withClue(fichero) { (fichero in entradas) shouldBe true } }
        entradas.getValue(ResearchBundle.SCHEMA) shouldContain "\"strengthSchemaVersion\": 1"
        entradas.getValue(ResearchBundle.README) shouldContain "`strength.db` v1"
        entradas.getValue(ResearchBundle.README) shouldContain "La fuerza"
    }

    "una serie arrastrada va igual por el CSV, el volcado y la restauración, y el diccionario la explica (capa C2a)" {
        // Un valor más del enum, por su nombre: ni las cabeceras ni la versión de strength.db cambian.
        val arrastrada = datos.copy(sets = datos.sets.map { it.copy(loadOrigin = LoadOrigin.CARRIED) })
        firstRow(StrengthSetCsv.file(arrastrada.sets)).getValue("load_origin") shouldBe "CARRIED"
        val contexto = ExportContext(
            exportedAt = "2026-10-21T20:00:00Z",
            exportedAtMillis = 1_792_612_000_000L,
            lectioSchemaVersion = 11,
            timingSchemaVersion = 1,
            appVersionCode = 3,
            strengthSchemaVersion = 1,
        )
        val leido = FullJsonReader.parse(
            FullJson.dump(ExportData(strength = arrastrada), contexto),
            expectedLectioSchema = 11,
            expectedStrengthSchema = 1,
        )
        leido.shouldBeInstanceOf<BackupParse.Ok>().backup.data.strength shouldBe arrastrada
        StrengthRestorePlan.of(arrastrada, StrengthKeys()).write shouldBe arrastrada

        val readme = VariableDictionary.readme("2026-10-21T18:00:00Z", 11, 1, 42, 1)
        withClue("qué es, y que su confianza no es la de su lectura") {
            readme shouldContain "`CARRIED`, **los mismos discos que la serie de"
            readme shouldContain "no\n  es la de esa lectura sino la del camino"
        }
        withClue("deja el tonelaje incompleto sin carga, como una sin medir") {
            readme shouldContain "una `CARRIED` con `load_kg` vacío"
        }
        withClue("y la cuenta del criterio 1, con las columnas de verdad de los CSV") {
            readme shouldContain "### La cuenta del criterio 1"
            readme shouldContain "`+discos-grosor`"
            readme shouldContain "`cfg_load_doubt_threshold` de 0,95"
            listOf("`raised_by = USER`", "`raised_by = DETECTOR`", "`answered_at`", "`set_start_micros`")
                .forEach { columna -> readme shouldContain columna }
        }
        withClue("una que acaba arrastrada se compara con la carga de su raíz, como en LoadAudit") {
            readme shouldContain "**Una que acaba con `load_origin = CARRIED`**"
        }
    }

    "el diccionario no deja pasar un guion por una medida, y cuenta los totales como el panel de la app" {
        // Las sesiones del PC de pega llevan series DETECTED con confianzas altas y salen en los CSV como cualquier
        // otra. El panel no las cuenta nunca; si el diccionario no dijera que hay que quitarlas, sus reglas las
        // meterían en los totales, y el paquete de un instrumento N = 1 haría pasar un guion por una medida (P1).
        val readme = VariableDictionary.readme("2026-10-17T18:00:00Z", 11, 1, 42, 1)

        withClue("el modo de prueba, con el mismo prefijo que miran la parada y el panel, y qué hacer con él") {
            readme shouldContain "`${StrengthDefinitions.REPLAY_ANALYZER_PREFIX}`"
            readme shouldContain "Quítalas antes de calcular"
        }
        withClue("solo las definitivas para la mejor serie, el 1RM, el descanso y la duración") {
            readme shouldContain "La mejor serie, el 1RM estimado, el descanso y la duración, solo de las sesiones"
            readme shouldContain "es **siempre incompleto**"
        }
        withClue("la mejor serie con alguna rep, y el descanso sin las que no eran una serie y del mismo ejercicio") {
            readme shouldContain "`rep_count > 0`"
            readme shouldContain "**después de quitar las que no eran una serie**"
        }
        withClue("una provisional no es solo «el vídeo no llegó entero», y sus vídeos siguen en la tableta") {
            readme shouldNotContain "cuyo vídeo no llegó entero"
            readme shouldContain "la del modo de prueba, que no lo será nunca"
            readme shouldNotContain "No están en la tableta"
            readme shouldContain "provisional sigue allí"
        }
        withClue("y la velocidad, en cm/s solo con el diámetro del disco de 20 kg, como en el registro") {
            readme shouldContain "mean_concentric_velocity_cm_per_s"
            readme shouldContain "sin él no hay escala"
        }
    }
})

/** Parte una línea de CSV en sus celdas, con las comillas de RFC 4180 (las de [Csv.cell]). */
private fun parseCells(line: String): List<String> {
    val cells = mutableListOf<String>()
    val current = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                current.append('"')
                i++
            }
            c == '"' -> quoted = !quoted
            c == ',' && !quoted -> {
                cells += current.toString()
                current.clear()
            }
            else -> current.append(c)
        }
        i++
    }
    cells += current.toString()
    return cells
}
