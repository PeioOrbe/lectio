package app.lectio.data.ingest.epub

import app.lectio.data.ingest.epub.TestEpubs.document
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/**
 * Las ramas del índice que los fixtures no recorren (G598): un `nav.xhtml` con listas `<ul>` en vez de
 * `<ol>`, uno que solo se reconoce por su `role="doc-toc"`, y dos entradas al mismo título sin que ninguna lo
 * nombre igual.
 */
class TocBranchesTest : StringSpec({
    fun entries(nav: String): List<TocEntry> =
        NavToc.entries(Html.parse(TestEpubs.xhtml(nav).toByteArray()), "OEBPS/nav.xhtml")

    "un índice anidado en <ul> da la profundidad de sus listas, como uno en <ol>" {
        for (list in listOf("ul", "ol")) {
            val nav = """<nav epub:type="toc"><$list><li><a href="a.xhtml">Parte</a>""" +
                """<$list><li><a href="b.xhtml">Capítulo</a></li></$list></li></$list></nav>"""
            withClue(list) { entries(nav).map { it.depth } shouldContainExactly listOf(1, 2) }
        }
    }

    "sin epub:type, el índice es el <nav> de role doc-toc, y no otro" {
        val pages = """<nav role="doc-pagelist"><ol><li><a href="a.xhtml#p1">1</a></li></ol></nav>"""
        val toc = """<nav role="doc-toc"><ol><li><a href="a.xhtml">Uno</a></li>""" +
            """<li><a href="b.xhtml">Dos</a></li></ol></nav>"""
        entries(pages + toc).map { it.label to it.path } shouldContainExactly
            listOf("Uno" to "OEBPS/a.xhtml", "Dos" to "OEBPS/b.xhtml")
        entries(pages) shouldBe emptyList()
    }

    "dos entradas al mismo título sin que ninguna lo nombre: se lo queda la primera, y la otra va a su sitio" {
        val docs = listOf(document("OEBPS/a.xhtml", "<h1>I</h1><p>Texto del capítulo.</p>"))
        val toc = entries(
            """<nav epub:type="toc"><ol><li><a href="a.xhtml">Parte primera</a>""" +
                """<ol><li><a href="a.xhtml">Capítulo 1</a></li></ol></li></ol></nav>""",
        )
        val paths = SpinePaths(docs)
        val layout = TocLayout.of(docs, toc, paths, NoteBodies.of(docs, paths))
        val title = docs.single().content.blocks.first() as XhtmlBlock.Title
        // el título conserva su texto y toma la profundidad de la primera entrada, «Parte primera»
        layout.titleLevel(document = 0, block = 0, title = title) shouldBe 1
        // y «Capítulo 1» queda como etiqueta delante de él, a su nivel
        layout.labelsAt(document = 0, block = 0).map { it.text to it.level } shouldContainExactly
            listOf("Capítulo 1" to 2)
    }
})
