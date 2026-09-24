package app.lectio.trainer.navigation

import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import kotlinx.serialization.Serializable

/**
 * Lo compilado del paquete `app.lectio.trainer.navigation`, que es donde vive la navegación entera:
 * las rutas tipadas de Destinations.kt y las clases que el compilador dejó junto a ellas.
 *
 * Se mira **lo compilado** y no el código fuente porque el fallo que esto vigila era invisible en el
 * fuente: `LectioNavHost.kt` llamaba a `ReaderRoute(...)` y compilaba contra una función del mismo
 * paquete —un puente de pantallas de relleno— en lugar de la del módulo, porque no estaba importada. En
 * el fuente se lee igual; en la clase, la llamada apunta a otro sitio.
 *
 * Las clases de `:app` llegan al test en un jar (`runtime_app_classes_jar`), pero se admite también un
 * directorio: lo que AGP ponga en el classpath no es un contrato. Si no encuentra ninguno de los dos
 * **falla**: una guarda que no puede comprobar nada no vale.
 */
internal object NavigationClasspath {
    private const val PACKAGE_NAME = "app.lectio.trainer.navigation"
    private const val PACKAGE_PATH = "app/lectio/trainer/navigation"
    private const val ANCHOR = "$PACKAGE_PATH/LectioNavHostKt.class"

    /** Los `.class` del paquete, con su contenido; la clave es el nombre del fichero. */
    val classFiles: Map<String, ByteArray> by lazy {
        val url = requireNotNull(javaClass.classLoader.getResource(ANCHOR)) {
            "no está $ANCHOR en el classpath del test: sin él no se puede comprobar la navegación"
        }
        val found = when (url.protocol) {
            "file" -> File(url.toURI()).parentFile
                .listFiles { f: File -> f.isFile && f.name.endsWith(".class") }
                .orEmpty()
                .associate { it.name to it.readBytes() }

            "jar" -> fromJar(url.toString())
            else -> error("$ANCHOR viene de $url, que no es un directorio ni un jar")
        }
        found.also { require(it.isNotEmpty()) { "no hay clases del paquete en $url" } }
    }

    /** Los `.class` del paquete dentro del jar que [jarUrl] nombra, sin entrar en los subpaquetes. */
    private fun fromJar(jarUrl: String): Map<String, ByteArray> {
        val path = jarUrl.removePrefix("jar:").substringBefore("!/")
        return ZipFile(File(URI(path))).use { zip ->
            zip.entries().asSequence()
                .filter { entry ->
                    val name = entry.name
                    !entry.isDirectory &&
                        name.startsWith("$PACKAGE_PATH/") &&
                        name.endsWith(".class") &&
                        '/' !in name.removePrefix("$PACKAGE_PATH/")
                }
                .associate { entry -> entry.name.substringAfterLast('/') to zip.getInputStream(entry).readBytes() }
        }
    }

    /** Todo lo compilado del paquete, como texto: los nombres del pozo de constantes se leen ahí. */
    val allBytesAsText: String by lazy {
        classFiles.values.joinToString(separator = "\u0000") { it.toString(Charsets.ISO_8859_1) }
    }

    /** Las clases del paquete que no son anidadas ni lambdas, cargadas sin inicializarlas. */
    val topLevelClasses: List<Class<*>> by lazy {
        classFiles.keys
            .map { it.removeSuffix(".class") }
            .filterNot { '$' in it }
            .map { Class.forName("$PACKAGE_NAME.$it", false, javaClass.classLoader) }
    }

    /**
     * Las rutas tipadas de Destinations.kt: las clases del paquete anotadas con `@Serializable`, que es
     * lo que la navegación pide para un destino tipado (docs/10 §22a). Se sacan por reflexión y no de una
     * lista escrita a mano para que un destino nuevo entre solo en la comprobación.
     */
    val routeClasses: List<Class<*>> by lazy {
        topLevelClasses.filter { it.isAnnotationPresent(Serializable::class.java) }
    }

    /** El nombre con que la navegación tipada llama a [route]: su nombre de serie, el de la clase. */
    fun serialName(route: Class<*>): String = route.name
}
