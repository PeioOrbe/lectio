package app.lectio.core.i18n

import java.io.File
import java.nio.file.Files

/**
 * Un repositorio de mentira para probar el lector de cadenas ([StringResources]) sin depender de qué
 * ficheros tenga hoy el de verdad: hoy ningún módulo tiene un `strings_*.xml`, y la guarda tiene que
 * verlos antes de que llegue el primero (G624).
 */
internal object StringFixtures {
    /** Una carpeta temporal que hace de raíz del repositorio y se borra al acabar. */
    inline fun <T> inRepo(block: (root: File) -> T): T {
        val root = Files.createTempDirectory("lectio-strings").toFile()
        return try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    /** Escribe en [path], relativo a [root], un fichero de recursos con [strings] como clave → texto. */
    fun write(
        root: File,
        path: String,
        vararg strings: Pair<String, String>,
    ): File {
        val file = File(root, path)
        checkNotNull(file.parentFile).mkdirs()
        val body = strings.joinToString("") { (key, text) -> "    <string name=\"$key\">$text</string>\n" }
        file.writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n$body</resources>\n", Charsets.UTF_8)
        return file
    }
}
