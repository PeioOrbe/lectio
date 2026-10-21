package app.lectio.data.ingest.epub.fixtures

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import java.net.URI
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * Los `.expected.txt` describen su fuente (docs/05 §7, como los de PDF): el texto de cada uno es, letra a
 * letra, el de los XHTML de `source/` que el spine lee de corrido, sin lo que el propio fixture marca con
 * [EpubFixtures.EXCLUDED]. Solo se ignoran los blancos, que son cosa de la composición. Los títulos se miran
 * aparte: cada uno es un título de la fuente o una etiqueta de su índice, y están todos los títulos de la
 * fuente, en su orden.
 *
 * No es un test del extractor —eso es `EpubFixturesTest`, que compara con los `.expected.txt` tal cual—: es
 * la garantía de que esos ficheros dicen lo que trae el libro, y no lo que el extractor dejó. La fuente se
 * lee con una regla trivial y con Jsoup por su cuenta, sin nada del extractor: el spine del OPF, el texto de
 * cada `<body>` y lo marcado fuera. Si el extractor cambia y alguien copia su salida encima del
 * `.expected.txt`, esto lo dice.
 */
class FixturesMatchExpectedTest : StringSpec({
    val property = FixtureGenerator.DIR_PROPERTY
    val dir = File(checkNotNull(System.getProperty(property)) { "falta $property" })

    "el cuerpo de cada .expected.txt es, letra a letra, el texto de su fuente" {
        EpubFixtures.READABLE.forAll { name ->
            val source = FixtureSource(File(dir, "source/$name"))
            val body = expectedLines(name).filterNot(::isHeading).joinToString("\n")
            withClue(name) { squash(body) shouldBe squash(source.bodyText()) }
        }
    }

    "cada título del .expected.txt es un título o una etiqueta del índice de la fuente, y están todos" {
        EpubFixtures.READABLE.forAll { name ->
            val source = FixtureSource(File(dir, "source/$name"))
            val headings = expectedLines(name).filter(::isHeading).map { it.trimStart('#').trim() }
            withClue(name) {
                headings.shouldNotBeEmpty()
                headings.forAll { it shouldBeIn source.headings() + source.tocLabels() }
                headings.filter { it in source.headings() } shouldContainExactly source.headings()
            }
        }
    }
})

private fun expectedLines(name: String): List<String> = EpubFixtures.text("$name.expected.txt").lines()

private fun isHeading(line: String): Boolean = line.startsWith("#")

/** Sin blancos: la composición decide los espacios y los saltos, y aquí solo se miran las letras. */
private fun squash(text: String): String = text.filterNot { it.isWhitespace() }

/** El árbol de `source/NOMBRE/` de un fixture, leído sin nada del extractor. */
private class FixtureSource(root: File) {
    private val container: Document = xml(File(root, "META-INF/container.xml"))
    private val opfFile: File = File(root, checkNotNull(container.selectFirst("rootfile")).attr("full-path"))
    private val opf: Document = xml(opfFile)
    private val manifest: List<Element> = opf.select("manifest > item")

    /** Los `<body>` de los XHTML que el spine lee de corrido, en su orden, sin lo marcado como fuera. */
    private val bodies: List<Element> = opf.select("spine > itemref")
        .filter { it.attr("linear") != "no" }
        .map { itemref -> manifest.first { it.id() == itemref.attr("idref") } }
        .map { item -> Jsoup.parse(fileOf(item), "UTF-8").body().also { it.select(excluded).remove() } }

    fun bodyText(): String = bodies.joinToString("\n") { body ->
        body.clone().also { it.select(HEADINGS).remove() }.text()
    }

    fun headings(): List<String> = bodies.flatMap { body -> body.select(HEADINGS).map { it.text() } }

    /** Las etiquetas del índice: las del `<nav epub:type="toc">` y las del `<navMap>` del NCX. */
    fun tocLabels(): List<String> {
        val nav = manifest.filter { "nav" in it.attr("properties").split(' ') }.flatMap { item ->
            Jsoup.parse(fileOf(item), "UTF-8").select("nav")
                .filter { "toc" in it.attr("epub:type").split(' ') }
                .flatMap { it.select("a") }
        }
        val ncx = manifest.filter { it.attr("media-type") == NCX_TYPE }.flatMap { item ->
            xml(fileOf(item)).select("navMap navLabel text")
        }
        return (nav + ncx).map { it.text().trim() }
    }

    private fun fileOf(item: Element): File = File(opfFile.parentFile, URI(item.attr("href")).path)

    private companion object {
        const val HEADINGS = "h1, h2, h3, h4, h5, h6"
        const val NCX_TYPE = "application/x-dtbncx+xml"
        val excluded = "[${EpubFixtures.EXCLUDED}]"

        fun xml(file: File): Document = Jsoup.parse(file.readText(), "", Parser.xmlParser())
    }
}
