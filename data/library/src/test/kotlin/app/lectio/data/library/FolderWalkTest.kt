package app.lectio.data.library

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/** El recorrido de la carpeta vigilada (G648): niveles, orden, ocultos y el tope de entradas. */
class FolderWalkTest : StringSpec({
    "se mira hasta el tercer nivel, como una biblioteca de Calibre, y no más hondo" {
        val tree = Tree()
            .dir("root", "Galdós")
            .dir("Galdós", "Trafalgar")
            .file("Trafalgar", "Trafalgar.epub")
            .dir("Trafalgar", "extra")
            .file("extra", "hondo.epub")
        val walk = FolderWalk.walk("root", tree::childrenOf)
        walk.files.map { it.name } shouldContainExactly listOf("Trafalgar.epub")
        walk.truncated shouldBe false
        tree.asked shouldContainExactly listOf("root", "Galdós", "Trafalgar")
    }

    "lo de arriba sale antes que lo de abajo, y dentro de cada carpeta por nombre" {
        val tree = Tree()
            .dir("root", "b")
            .file("root", "Zola.epub")
            .file("root", "azorín.epub")
            .dir("root", "a")
            .file("b", "b1.epub")
            .file("a", "a1.epub")
        FolderWalk.walk("root", tree::childrenOf).files.map { it.name } shouldContainExactly
            listOf("azorín.epub", "Zola.epub", "a1.epub", "b1.epub")
    }

    "lo oculto no sale ni se recorre, y las carpetas no salen como fichero" {
        val tree = Tree()
            .file("root", ".nomedia")
            .dir("root", ".thumbnails")
            .file(".thumbnails", "oculto.epub")
            .dir("root", "Libros")
            .file("Libros", "visible.epub")
        val walk = FolderWalk.walk("root", tree::childrenOf)
        walk.files.map { it.name } shouldContainExactly listOf("visible.epub")
        walk.files.none { it.isDirectory } shouldBe true
        (".thumbnails" in tree.asked) shouldBe false
    }

    "con más entradas que el tope se corta y lo dice; justo en el tope no" {
        val exact = Tree().files("root", FolderWalk.MAX_ENTRIES)
        FolderWalk.walk("root", exact::childrenOf).let { walk ->
            walk.files.size shouldBe FolderWalk.MAX_ENTRIES
            walk.truncated shouldBe false
        }
        val over = Tree().files("root", FolderWalk.MAX_ENTRIES - 1).dir("root", "zz").file("zz", "detrás.epub")
        FolderWalk.walk("root", over::childrenOf).let { walk ->
            // la carpeta cuenta como entrada: con ella se llega al tope y su fichero se queda sin mirar
            walk.files.size shouldBe FolderWalk.MAX_ENTRIES - 1
            walk.truncated shouldBe true
        }
    }
})

/** Un árbol de mentira: cada carpeta con sus hijos, en el orden en que se añadieron (el walk los ordena). */
private class Tree {
    private val children = mutableMapOf<String, MutableList<FolderWalk.Child>>()
    val asked = mutableListOf<String>()

    fun dir(
        parent: String,
        name: String,
    ) = add(parent, FolderWalk.Child(name, name, DIRECTORY, isDirectory = true))

    fun file(
        parent: String,
        name: String,
    ) = add(parent, FolderWalk.Child(name, name, EPUB, isDirectory = false))

    fun files(
        parent: String,
        count: Int,
    ) = apply {
        repeat(count) { file(parent, "libro-${it.toString().padStart(NAME_DIGITS, '0')}.epub") }
    }

    fun childrenOf(parentId: String): List<FolderWalk.Child> {
        asked += parentId
        return children[parentId].orEmpty()
    }

    private fun add(
        parent: String,
        child: FolderWalk.Child,
    ) = apply {
        children.getOrPut(parent) { mutableListOf() } += child
    }
}

private const val DIRECTORY = "vnd.android.document/directory"
private const val EPUB = "application/epub+zip"

/** Con ceros a la izquierda, el orden por nombre es el de creación. */
private const val NAME_DIGITS = 5
