package app.lectio.data.export

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * `highlights.csv`: los subrayados del lector cómodo en el paquete, con su color y su nota (v12, fase 11,
 * G594).
 *
 * Lo que se vigila: que el orden de las columnas sea el del diccionario, que la cita y la nota —prosa con
 * comas, comillas y saltos de línea— vayan enteras en su celda, que el color vaya por su nombre y que un
 * subrayado **sin nota** deje la celda vacía en vez de escribir algo que nadie escribió.
 */
class HighlightCsvTest : StringSpec({

    /** La celda de [columna] en la fila del subrayado, buscada por el nombre y no por la posición. */
    fun celda(
        fila: List<String>,
        columna: String,
    ): String = fila[HighlightCsv.HEADER.indexOf(columna)]

    "las columnas son las del diccionario, en su orden" {
        HighlightCsv.HEADER shouldBe listOf(
            "highlight_id",
            "text_id",
            "start_offset",
            "end_offset",
            "quote",
            "color",
            "note",
            "created_at",
            "updated_at",
        )
    }

    "un subrayado sale con su tramo del cuerpo entero, su color por su nombre, su nota y sus dos instantes" {
        val fila = HighlightCsv.row(FullExport.highlight())

        fila shouldBe listOf(
            "h1",
            "t1",
            "120",
            "240",
            "La Luna tira del agua,\ndos veces al día.",
            "GREEN",
            "Vuelve en el capítulo 7, \"la marea\".",
            "2026-09-28T11:00:50Z",
            "2026-09-28T11:03:20Z",
        )
        withClue("updated_at es el último cambio y no se confunde con created_at") {
            (celda(fila, "updated_at") > celda(fila, "created_at")) shouldBe true
        }
    }

    "uno sin nota deja la celda vacía: null es «sin nota», no una nota" {
        val sinNota = FullExport.highlight().copy(note = null)

        celda(HighlightCsv.row(sinNota), "note") shouldBe ""
    }

    "la cita con un salto de línea y la nota con comillas van enteras, entrecomilladas como manda el CSV" {
        val fichero = HighlightCsv.file(listOf(FullExport.highlight()))

        fichero shouldBe HighlightCsv.HEADER.joinToString(",") + "\n" +
            "h1,t1,120,240,\"La Luna tira del agua,\ndos veces al día.\",GREEN," +
            "\"Vuelve en el capítulo 7, \"\"la marea\"\".\",2026-09-28T11:00:50Z,2026-09-28T11:03:20Z\n"
    }
})
