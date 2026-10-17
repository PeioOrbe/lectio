package app.lectio.feature.bookreader.tools

import android.content.Intent
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * El manifiesto de `:feature:bookreader` declara lo que busca el diccionario (G610), y nada más. Desde Android 11
 * el sistema solo deja ver a otra app si el manifiesto dice qué se busca: sin el `<queries>` de
 * `ACTION_PROCESS_TEXT` sobre `text/plain`, [ProcessTextApps.query] devolvería una lista vacía en cualquier móvil y
 * la hoja diría que no hay diccionario aunque lo hubiera. Los tests de Robolectric no lo ven, porque su
 * `PackageManager` no aplica la visibilidad de paquetes: por eso se lee el fichero.
 *
 * Se compara con lo que pregunta el código —la acción de `Intent` y [ProcessTextApps.MIME_TYPE]—, no con un texto
 * copiado, para que cambiar uno sin el otro rompa aquí. Y el manifiesto no pide ningún permiso ni la visibilidad de
 * todos los paquetes (`QUERY_ALL_PACKAGES`): el diccionario no usa la red (regla 7) ni necesita ver otra cosa.
 */
class DictionaryQueriesTest : StringSpec({

    "el manifiesto busca ACTION_PROCESS_TEXT sobre text/plain, la misma intención que pregunta el código" {
        val intents = manifest().children("queries").flatMap { it.children("intent") }
        val processText = intents.filter { intent ->
            intent.children("action").any { it.android("name") == Intent.ACTION_PROCESS_TEXT }
        }
        withClue("ningún <intent> de <queries> busca ${Intent.ACTION_PROCESS_TEXT}") {
            processText.isEmpty() shouldBe false
        }
        processText.flatMap { intent -> intent.children("data").map { it.android("mimeType") } } shouldContain
            ProcessTextApps.MIME_TYPE
    }

    "lo que busca es solo esa intención: ningún paquete por nombre ni ningún proveedor" {
        val queries = manifest().children("queries").flatMap { it.childElements() }
        queries.map { it.tagName }.distinct() shouldContainExactly listOf("intent")
    }

    "el manifiesto no pide ningún permiso, tampoco el de ver todos los paquetes" {
        val permissions = manifest().childElements()
            .filter { it.tagName.startsWith("uses-permission") }
            .map { it.android("name") }
        withClue("permisos en el manifiesto de :feature:bookreader") { permissions.shouldBeEmpty() }
    }
})

/** El `<manifest>` de `:feature:bookreader`, leído del disco desde la raíz del repositorio. */
private fun manifest(): Element {
    var dir = File("").absoluteFile
    while (!File(dir, "settings.gradle.kts").isFile) {
        dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
    }
    val file = File(dir, MANIFEST)
    check(file.isFile) { "no está $MANIFEST" }
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    return factory.newDocumentBuilder().parse(file).documentElement
}

/** Los hijos elementos de este elemento, en orden. */
private fun Element.childElements(): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

/** Los hijos de este elemento con la etiqueta [tag]. */
private fun Element.children(tag: String): List<Element> = childElements().filter { it.tagName == tag }

/** El atributo `android:[name]`. */
private fun Element.android(name: String): String = getAttributeNS(ANDROID_NS, name)

private const val MANIFEST = "feature/bookreader/src/main/AndroidManifest.xml"
private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
