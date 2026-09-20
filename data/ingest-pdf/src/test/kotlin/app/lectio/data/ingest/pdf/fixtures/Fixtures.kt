package app.lectio.data.ingest.pdf.fixtures

import java.io.File

/**
 * Los fixtures de docs/05 §7 que viven en `src/test/resources/fixtures/`: cada PDF con su
 * `.expected.txt` y, en `source/`, el texto fuente del que salen los dos ([FixtureSource]).
 * Los PDF los escribe [FixtureGenerator]; los tests los leen del classpath.
 *
 * Los `.expected.txt` están en el formato exacto de `EditableText.from` (un párrafo o un título por
 * línea, sin salto al final) y el `.expected-notes.txt`, en el de `ComposedText.footnotes` unidas por
 * `\n`: el test de la cadena completa los compara tal cual, sin `trim`.
 */
internal object Fixtures {
    const val BOOK = "libro-encabezado-repetido"
    const val TWO_COLUMNS = "academico-dos-columnas"
    const val HYPHENATED = "justificado-con-guiones"
    const val FOOTNOTES = "notas-al-pie"
    const val SCANNED = "escaneado"
    const val PROTECTED = "protegido"

    /** Contraseña de usuario de [PROTECTED]. */
    const val PASSWORD = "lectio"

    /** Los fixtures con capa de texto, que tienen texto fuente. */
    val WITH_TEXT = listOf(BOOK, TWO_COLUMNS, HYPHENATED, FOOTNOTES, PROTECTED)

    /** Páginas de cada fixture. */
    val PAGES = mapOf(BOOK to 8, TWO_COLUMNS to 3, HYPHENATED to 2, FOOTNOTES to 3, SCANNED to 4, PROTECTED to 1)

    fun bytes(file: String): ByteArray = checkNotNull(Fixtures::class.java.getResourceAsStream("/fixtures/$file")) {
        "no está el fixture $file en src/test/resources/fixtures"
    }.use { it.readBytes() }

    fun text(file: String): String = bytes(file).toString(Charsets.UTF_8)

    fun source(name: String): String = text("source/$name.src.txt")

    /** El fixture copiado a [dir], para abrirlo por una URI `file://` como abriría el ContentResolver. */
    fun copy(
        file: String,
        dir: File,
    ): File = File(dir, file).also { it.writeBytes(bytes(file)) }
}
