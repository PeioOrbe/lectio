package app.lectio.data.export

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
