package app.lectio.trainer

import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * **El informe del fusionado de manifiestos** (`manifest-merger-<variante>-report.txt`), leído como lo escribe AGP: el
 * analizador que comparten las guardas de origen de los permisos, [NetworkPermissionOriginTest] (la regla 7) y
 * [CameraPermissionOriginTest] (fase 12, contrato de la capa B §6.3). Estaba dentro de la primera y se sacó aquí al
 * nacer la segunda: dos copias del mismo analizador acaban leyendo el informe de dos maneras (G309).
 *
 * Se lee el **informe** y no el manifiesto fusionado: el manifiesto dice qué hay, y solo el informe dice quién lo
 * trajo. Su ruta llega por la propiedad [REPORT_PROPERTY], que pone `app/build.gradle.kts` junto con la dependencia de
 * la tarea que lo escribe. **Sin la propiedad o sin el fichero, [real] falla**: una guarda que no encuentra lo que mira
 * no puede pasar en vacío.
 *
 * El formato: la clave de cada elemento (`uses-permission#android.permission.INTERNET`, `application`) va en la
 * columna 0 y sus orígenes debajo, también en la columna 0, empezando por «ADDED from», «MERGED from» o
 * «INJECTED from»; los atributos van después, sangrados con un tabulador, y los orígenes de cada atributo con dos. El
 * bloque de un elemento acaba en la siguiente línea de la columna 0 que no es un origen: la clave del siguiente.
 */
internal object ManifestMergerReport {
    /** La que pone `app/build.gradle.kts` en los tests de :app, con la ruta del informe de su variante. */
    const val REPORT_PROPERTY = "lectio.manifestMergerReport"

    /** El origen de lo que declara el manifiesto de la propia app, que el informe no pone entre corchetes. */
    const val APP_MODULE = ":app"

    private val ORIGIN_PREFIXES = listOf("ADDED from ", "MERGED from ", "INJECTED from ")

    /** El informe real, leído una vez. Sin la propiedad o sin el fichero, falla diciendo por qué. */
    val real: List<String> by lazy {
        val path = withClue(
            "falta la propiedad $REPORT_PROPERTY: la pone app/build.gradle.kts en testDebugUnitTest; " +
                "sin ella no hay informe del fusionado y las guardas de origen no pueden mirar nada",
        ) { System.getProperty(REPORT_PROPERTY).shouldNotBeNull() }
        val file = File(path)
        withClue("el informe del fusionado no está en $path: las guardas de origen no pueden mirar nada") {
            file.isFile shouldBe true
        }
        file.readText().lines()
    }

    /** Un informe de mentira, con las líneas tal como las escribe AGP: para probar las guardas en negativo. */
    fun fake(vararg lines: String): List<String> = listOf("-- Merging decision tree log ---") + lines

    /** Los orígenes del elemento [key] (`uses-permission#…`), o `null` si el informe no lo tiene. */
    fun elementOrigins(
        report: List<String>,
        key: String,
    ): Set<String>? = blockOf(report, key)
        ?.filterNot { it.startsWith("\t") }
        ?.mapNotNull(::originOf)
        ?.toSet()

    /** Los orígenes del atributo [attribute] del elemento [key], o `null` si falta el uno o el otro. */
    fun attributeOrigins(
        report: List<String>,
        key: String,
        attribute: String,
    ): Set<String>? {
        val block = blockOf(report, key).orEmpty()
        val at = block.indexOf("\t$attribute")
        return if (at < 0) {
            null
        } else {
            block.drop(at + 1)
                .takeWhile { it.startsWith("\t\t") }
                .mapNotNull { originOf(it.trimStart('\t')) }
                .toSet()
        }
    }

    /**
     * Un origen sin su versión: `com.squareup.okhttp3:okhttp-android:5.5.0` → `com.squareup.okhttp3:okhttp-android`.
     * Un módulo del proyecto (`:qgen:remote`) y la propia app no llevan versión y salen tal cual. Es lo que deja
     * admitir una biblioteca **por grupo y artefacto**, sin atar la guarda a la versión que suba Dependabot.
     */
    fun withoutVersion(origin: String): String =
        if (origin.startsWith(":")) origin else origin.split(':').take(2).joinToString(":")

    /** Las líneas que siguen a la clave [key] hasta la del elemento siguiente, o `null` si no está. */
    private fun blockOf(
        report: List<String>,
        key: String,
    ): List<String>? {
        val start = report.indexOf(key)
        return if (start < 0) {
            null
        } else {
            report.drop(start + 1).takeWhile { it.startsWith("\t") || originOf(it) != null }
        }
    }

    /**
     * El módulo o la biblioteca de una línea de origen: lo que va entre corchetes, que es como el informe nombra un
     * módulo del proyecto (`[:qgen:remote]`) o una biblioteca (`[androidx.work:work-runtime:…]`). Sin corchetes, el
     * origen es el manifiesto de la propia app, que el informe nombra por su ruta.
     */
    private fun originOf(line: String): String? = ORIGIN_PREFIXES
        .firstOrNull { line.startsWith(it) }
        ?.let { prefix -> line.removePrefix(prefix) }
        ?.let { source ->
            if (source.startsWith("[")) source.substringAfter("[").substringBefore("]") else APP_MODULE
        }
}
