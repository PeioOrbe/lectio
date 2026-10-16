package app.lectio.data.export

import app.lectio.core.model.DiscSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Los cinco ficheros de la fuerza en el paquete de investigación (fase 12): que cada fila case con su cabecera, que
 * un nulo sea una celda vacía y no un cero, que el inventario viaje entero en su celda JSON y que la cola de subida no
 * viaje.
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
