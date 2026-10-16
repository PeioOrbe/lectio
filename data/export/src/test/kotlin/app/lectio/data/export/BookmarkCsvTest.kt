package app.lectio.data.export

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * `bookmarks.csv`: los marcadores del lector cómodo en el paquete (v12, fase 11, G594).
 *
 * Lo que se vigila es lo que un fichero de datos puede decir mal sin que nadie lo note: que una columna se
 * mueva de sitio —el orden es contrato y se lee por posición— y que la cita, que es prosa con comas,
 * comillas y rayas, parta la fila en más celdas de las que tiene.
 */
class BookmarkCsvTest : StringSpec({

    "las columnas son las del diccionario, en su orden" {
        BookmarkCsv.HEADER shouldBe listOf("bookmark_id", "text_id", "body_offset", "quote", "created_at")
    }

    "un marcador sale con su offset del cuerpo entero, su cita tal cual y su instante" {
        BookmarkCsv.row(FullExport.bookmark()) shouldBe listOf(
            "m1",
            "t1",
            "431",
            "—¿Y si la marea no vuelve? —preguntó, «por si acaso».",
            "2026-09-28T11:01:40Z",
        )
    }

    "la cita con una coma va entrecomillada, así que la fila no se parte en otra celda" {
        val fichero = BookmarkCsv.file(listOf(FullExport.bookmark()))

        fichero shouldBe BookmarkCsv.HEADER.joinToString(",") + "\n" +
            "m1,t1,431,\"—¿Y si la marea no vuelve? —preguntó, «por si acaso».\",2026-09-28T11:01:40Z\n"
        withClue("y sin marcadores, la cabecera sola") {
            BookmarkCsv.file(emptyList()) shouldBe BookmarkCsv.HEADER.joinToString(",") + "\n"
        }
    }
})
