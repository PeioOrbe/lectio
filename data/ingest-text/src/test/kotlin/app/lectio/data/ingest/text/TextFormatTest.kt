package app.lectio.data.ingest.text

import app.lectio.core.model.TextSource
import app.lectio.engine.ingest.DocumentComposer
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class TextFormatTest : StringSpec({
    data class Case(
        val mime: String?,
        val name: String?,
        val format: TextFormat?,
    )

    "basta con que encaje la extensión o el tipo; solo se rechaza si no encaja ninguno" {
        listOf(
            Case("text/plain", "notas.txt", TextFormat.PLAIN),
            Case("text/plain; charset=ISO-8859-1", "notas.txt", TextFormat.PLAIN),
            Case("text/plain", "sin-extension", TextFormat.PLAIN),
            Case("text/plain", "registro.log", TextFormat.PLAIN),
            Case("text/plain", "apuntes.md", TextFormat.MARKDOWN),
            Case("text/markdown", "apuntes.md", TextFormat.MARKDOWN),
            Case("text/x-markdown", null, TextFormat.MARKDOWN),
            Case("TEXT/MARKDOWN", "apuntes.txt", TextFormat.MARKDOWN),
            Case("application/octet-stream", "apuntes.markdown", TextFormat.MARKDOWN),
            Case("application/octet-stream", "Notas.TXT", TextFormat.PLAIN),
            Case(null, "apuntes.md", TextFormat.MARKDOWN),
            Case(null, "libro.txt", TextFormat.PLAIN),
            Case("", "libro.txt", TextFormat.PLAIN),
            Case("application/octet-stream", "libro.pdf", null),
            Case(null, "sin-extension", null),
            Case(null, null, null),
            Case("application/epub+zip", "libro.epub", null),
            Case("text/html", "pagina.html", null),
            // la extensión vale aunque el tipo sea otro, y el tipo aunque la extensión no diga nada: lo
            // que no es texto lo para `looksBinary` al leer los bytes, no el nombre
            Case("application/pdf", "libro.txt", TextFormat.PLAIN),
            Case("application/zip", "apuntes.md", TextFormat.MARKDOWN),
            Case("text/html", "notas.txt", TextFormat.PLAIN),
            Case("text/plain", "libro.pdf", TextFormat.PLAIN),
        ).forAll { case -> TextFormat.of(case.mime, case.name) shouldBe case.format }
    }

    "un .epub es del extractor de EPUB aunque el tipo diga texto o Markdown (G598)" {
        listOf(
            Case("text/plain", "libro.epub", null),
            Case("text/plain; charset=UTF-8", "Mi libro.EPUB", null),
            Case("text/markdown", "libro.epub", null),
            Case("text/x-markdown", "libro.epub", null),
            Case("application/octet-stream", "libro.epub", null),
            Case(null, "libro.epub", null),
            // lo que solo se parece no se toca
            Case("text/plain", "libro.epub.txt", TextFormat.PLAIN),
            Case("text/plain", "epub", TextFormat.PLAIN),
        ).forAll { case -> TextFormat.of(case.mime, case.name) shouldBe case.format }
    }

    "cada formato se guarda con su fuente" {
        TextFormat.PLAIN.source shouldBe TextSource.TXT
        TextFormat.MARKDOWN.source shouldBe TextSource.MARKDOWN
    }

    "el título por defecto es el nombre del fichero sin su extensión, con los guiones bajos como espacios (G905)" {
        listOf(
            "Mi libro.txt" to "Mi libro",
            "apuntes.de.clase.md" to "apuntes.de.clase",
            "sin-extension" to "sin-extension",
            ".oculto" to ".oculto",
            "  espacios .txt " to "espacios",
            "el_libro_sin_espacios.txt" to "el libro sin espacios",
            "dos__guiones_bajos_.md" to "dos guiones bajos",
            "___.txt" to null,
            "" to null,
            null to null,
        ).forAll { (name, title) -> TextFormat.titleOf(name) shouldBe title }
    }

    "sin nombre del sistema, el nombre se lee al final de la URI, también de un identificador de documento" {
        listOf(
            "libro.txt" to "libro.txt",
            "primary:Download/Libros/libro.txt" to "libro.txt",
            "primary:libro.md" to "libro.md",
            "C:\\Users\\ana\\libro.txt" to "libro.txt",
            "msf:1234" to "1234",
            "carpeta/" to null,
            null to null,
        ).forAll { (segment, name) -> TextFormat.fileNameOf(segment) shouldBe name }
    }

    "de los bytes al documento: el frontmatter da el título, y si no hay, el nombre del fichero" {
        val md = "---\ntitle: Del frontmatter\n---\n\nTexto.".toByteArray()
        TextDocuments.parse(md, TextFormat.MARKDOWN, "fichero").meta.title shouldBe "Del frontmatter"
        TextDocuments.parse("Texto.".toByteArray(), TextFormat.MARKDOWN, "fichero").meta.title shouldBe "fichero"
        val txt = TextDocuments.parse(Fixtures.bytes("latin1.txt"), TextFormat.PLAIN, "latin1")
        txt.meta.title shouldBe "latin1"
        txt.meta.hasGeometry shouldBe false
        Fixtures.editable(txt) shouldBe Fixtures.expected("latin1.txt")
        // un Markdown leído como texto plano conserva sus marcas: el formato decide el parser
        DocumentComposer.compose(TextDocuments.parse("# Título\n\nTexto.".toByteArray(), TextFormat.PLAIN, null))
            .body shouldBe "# Título\nTexto."
    }

    "el título y el autor salen sin parsear el cuerpo, y son los mismos que parseándolo" {
        val md = "---\ntitle: Del frontmatter\nauthor: Ana\nlang: es\n---\n\n# Título\n\nTexto.".toByteArray()
        TextDocuments.meta(md, TextFormat.MARKDOWN, "fichero").let {
            it.title shouldBe "Del frontmatter"
            it.author shouldBe "Ana"
            it.language shouldBe "es"
            it.hasGeometry shouldBe false
        }
        // sin frontmatter, y con un cierre `...`, el nombre del fichero
        TextDocuments.meta("# Título\n\nTexto.".toByteArray(), TextFormat.MARKDOWN, "fichero").title shouldBe "fichero"
        TextDocuments.meta("---\ntitle: Con puntos\n...\n\nTexto.".toByteArray(), TextFormat.MARKDOWN, null)
            .title shouldBe "Con puntos"
        TextDocuments.meta(Fixtures.bytes("latin1.txt"), TextFormat.PLAIN, "latin1").let {
            it.title shouldBe "latin1"
            it.author.shouldBeNull()
            it.hasGeometry shouldBe false
        }
        listOf("ejemplo.md" to TextFormat.MARKDOWN, "latin1.txt" to TextFormat.PLAIN).forAll { (name, format) ->
            val bytes = Fixtures.bytes(name)
            TextDocuments.meta(bytes, format, "del fichero") shouldBe
                TextDocuments.parse(bytes, format, "del fichero").meta
        }
    }
})
