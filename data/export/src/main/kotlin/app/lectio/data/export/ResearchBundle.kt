package app.lectio.data.export

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Un fichero del paquete: su nombre dentro del `.zip` y su contenido.
 *
 * El contenido es texto porque todo lo que va en el paquete lo es —CSV, el `README.md` y el
 * `schema.json`— y tenerlo en memoria permite comprobar la coherencia **antes** de escribir nada:
 * un `.zip` a medias es peor que ninguno.
 */
data class BundleEntry(
    val name: String,
    val content: String,
)

/**
 * `lectio-research-bundle.zip` (docs/03 §5): los CSV, el `README.md` con el diccionario de variables
 * y el `schema.json`.
 *
 * **El orden importa y no es alfabético.** `README.md` va el primero para que sea lo primero que se
 * ve al abrirlo: es lo que dice qué significa cada columna y qué no se puede comparar con qué, y un
 * paquete cuyo diccionario aparece entre `questions.csv` y `sessions.csv` se lee sin leerlo.
 *
 * **Reproducible**: la marca de tiempo de cada entrada es la de la exportación y no la del reloj al
 * escribir, así que dos exportaciones de los mismos datos dan el mismo fichero byte a byte. No es
 * cosmético: permite comprobar que un paquete no se ha tocado comparando su huella.
 */
object ResearchBundle {
    const val README = "README.md"
    const val SCHEMA = "schema.json"

    /**
     * Escribe el paquete en [out], que **no se cierra**: lo abrió quien llama y es quien sabe si es
     * un fichero, un `content://` o un buffer de un test.
     *
     * @param exportedAtMillis la marca de tiempo de todas las entradas.
     */
    fun write(
        out: OutputStream,
        entries: List<BundleEntry>,
        exportedAtMillis: Long,
    ) {
        require(entries.isNotEmpty()) { "un paquete sin ficheros no es un paquete" }
        val repetidos = entries.groupBy { it.name }.filterValues { it.size > 1 }.keys
        require(repetidos.isEmpty()) { "dos ficheros con el mismo nombre en el paquete: $repetidos" }
        require(entries.any { it.name == README }) { "el paquete tiene que llevar su diccionario ($README)" }

        val zip = ZipOutputStream(out)
        ordered(entries).forEach { entry ->
            zip.putNextEntry(ZipEntry(entry.name).apply { time = exportedAtMillis })
            zip.write(entry.content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        // `finish` y no `close`: cierra el zip sin cerrar el flujo de quien llama.
        zip.finish()
    }

    /** El diccionario primero, el esquema después y los datos detrás, cada grupo en orden alfabético. */
    internal fun ordered(entries: List<BundleEntry>): List<BundleEntry> =
        entries.sortedWith(compareBy({ rank(it.name) }, { it.name }))

    private fun rank(name: String): Int = when (name) {
        README -> 0
        SCHEMA -> 1
        else -> 2
    }
}

/**
 * `schema.json`: qué columnas trae cada fichero del paquete, en su orden.
 *
 * Describe **lo que hay dentro de este paquete**, no el esquema de `lectio.db`: son cosas distintas
 * y confundirlas llevaría a buscar en el CSV una columna que solo existe en la base. Sale de las
 * cabeceras de verdad y no de una lista escrita aparte, que es como se desincronizan.
 */
object BundleSchema {
    fun json(
        tables: Map<String, List<String>>,
        lectioSchemaVersion: Int,
        timingSchemaVersion: Int,
        strengthSchemaVersion: Int,
    ): String {
        val cuerpo = tables.toSortedMap().entries.joinToString(",\n") { (file, columns) ->
            val cols = columns.joinToString(", ") { "\"${it}\"" }
            """    "$file": [$cols]"""
        }
        return """
            |{
            |  "describes": "los ficheros de este paquete, no el esquema de lectio.db",
            |  "lectioSchemaVersion": $lectioSchemaVersion,
            |  "timingSchemaVersion": $timingSchemaVersion,
            |  "strengthSchemaVersion": $strengthSchemaVersion,
            |  "tables": {
            |$cuerpo
            |  }
            |}
        """.trimMargin()
    }
}
