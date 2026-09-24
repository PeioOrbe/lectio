package app.lectio.data.export

import java.util.Locale

/**
 * Escritura de CSV para el paquete de investigación (docs/03 §5).
 *
 * **Dos convenciones, y las dos van escritas en el diccionario** ([VariableDictionary]), porque un
 * fichero que se abre en R o en Python seis meses después no admite adivinanzas:
 *
 *  - **Separador de campos `,` y separador decimal `.`**, no la coma decimal del español. Es lo que
 *    leen `read.csv` y `pandas.read_csv` sin argumentos, y mezclar las dos comas rompería cada fila
 *    con un número. Por eso todo número se formatea con [Locale.ROOT] y no con el idioma del móvil:
 *    con el móvil en español, `String.format("%.3f", 0.85)` daría `0,85` y partiría la columna en dos.
 *  - **Una celda vacía es «no hay dato», nunca un cero.** Ver [CsvRow.number].
 */
object Csv {
    const val SEPARATOR = ','

    private const val NEEDS_QUOTES = ",\"\n\r"

    /**
     * Una celda, escapada según RFC 4180: se entrecomilla si lleva separador, comillas o salto de
     * línea, y las comillas de dentro se duplican.
     *
     * Hace falta de verdad y no por formalidad: los títulos de los textos importados y los
     * enunciados de las preguntas llevan comas, comillas latinas y rayas de diálogo (docs/05).
     */
    fun cell(value: String): String =
        if (value.any { it in NEEDS_QUOTES }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    fun row(values: List<String>): String = values.joinToString(SEPARATOR.toString()) { cell(it) }

    /**
     * El fichero entero, con su cabecera y **con salto final**, que es lo que espera un lector de líneas.
     *
     * Exige que cada fila tenga tantas celdas como la cabecera, y falla si no. Es la guarda del fallo
     * más caro de un CSV: una columna de más o de menos no rompe nada al escribirla, **desplaza todas
     * las de la derecha**, y quien lo lea seis meses después analizará una variable creyendo que es
     * otra. Vale más una exportación que no sale que una que miente.
     */
    fun file(
        header: List<String>,
        rows: List<List<String>>,
    ): String {
        rows.forEachIndexed { i, cells ->
            require(cells.size == header.size) {
                "la fila $i tiene ${cells.size} celdas y la cabecera ${header.size}: las columnas se desplazarían"
            }
        }
        return (listOf(row(header)) + rows.map { row(it) }).joinToString("\n", postfix = "\n")
    }
}

/**
 * Los valores de una fila, en el orden en que se piden.
 *
 * Es una clase y no una lista de `String` para que la conversión de cada tipo pase por un solo
 * sitio: la diferencia entre «0» y «no se midió» es la que este proyecto no puede equivocar
 * (docs/00 P1), y dejarla en manos de quien escribe cada columna es como se cuela un cero.
 */
class CsvRow {
    private val values = mutableListOf<String>()

    fun text(value: String?): CsvRow = add(value.orEmpty())

    fun int(value: Int?): CsvRow = add(value?.toString().orEmpty())

    fun long(value: Long?): CsvRow = add(value?.toString().orEmpty())

    /**
     * Un booleano como `1`/`0`.
     *
     * Acepta `null` por la misma razón que [number]: hay banderas que pueden no haberse registrado
     * —el `powerSaveActive` de los pasos migrados—, y un `0` ahí diría «se comprobó y estaba
     * apagado», que es una afirmación que nadie hizo.
     */
    fun flag(value: Boolean?): CsvRow = add(value?.let { if (it) "1" else "0" }.orEmpty())

    /**
     * Un número real, con [decimals] decimales y punto decimal.
     *
     * **`null` deja la celda vacía y nunca escribe `0`**: en este proyecto «sin medir» no es cero
     * (docs/00 P1), y en un análisis la diferencia es todo. Una comprensión vacía significa que esa
     * lectura no tuvo preguntas que puntuaran; un cero significaría que se respondieron y se
     * fallaron todas. Los dos casos existen y no se pueden confundir.
     */
    fun number(
        value: Double?,
        decimals: Int = 3,
    ): CsvRow = add(value?.let { String.format(Locale.ROOT, "%.${decimals}f", it) }.orEmpty())

    fun build(): List<String> = values.toList()

    private fun add(value: String): CsvRow {
        values += value
        return this
    }
}
