package app.lectio.feature.bookreader.page

import app.lectio.feature.bookreader.BookReaderIntent
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/** El desplazamiento continuo: hasta dónde llega, cuándo pide el paso y cómo se rebasa al llegar la página. */
class PageScrollTest : StringSpec({
    fun scroll() = PageScroll().apply { height = 1000f }

    "sin página de al lado no se mueve hacia ella, y lo que no se mueve no se consume" {
        val scroll = scroll()
        val sent = mutableListOf<BookReaderIntent>()
        scroll.scrollBy(-300f, canBack = false, canForward = true) { sent += it } shouldBe 0f
        scroll.scrollBy(300f, canBack = false, canForward = false) { sent += it } shouldBe 0f
        scroll.offset shouldBe 0f
        sent.shouldBeEmpty()
    }

    "al cruzar la mitad pide la siguiente una sola vez, y al llegar el texto se queda donde estaba" {
        val scroll = scroll()
        val sent = mutableListOf<BookReaderIntent>()
        scroll.scrollBy(400f, canBack = false, canForward = true) { sent += it }
        sent.shouldBeEmpty()
        scroll.scrollBy(200f, canBack = false, canForward = true) { sent += it }
        scroll.scrollBy(100f, canBack = false, canForward = true) { sent += it }
        sent shouldContainExactly listOf(BookReaderIntent.Next)
        scroll.arrived(turned = true)
        scroll.offset shouldBe -300f
    }

    "hacia atrás pide la anterior y rebasa al revés" {
        val scroll = scroll()
        val sent = mutableListOf<BookReaderIntent>()
        scroll.scrollBy(-600f, canBack = true, canForward = true) { sent += it }
        sent shouldContainExactly listOf(BookReaderIntent.Previous)
        scroll.arrived(turned = false)
        scroll.offset shouldBe 400f
    }

    "una página que llega sin haberla pedido desplazando sale arriba del todo" {
        val scroll = scroll()
        scroll.scrollBy(300f, canBack = true, canForward = true) {}
        scroll.arrived(turned = true)
        scroll.offset shouldBe 0f
        scroll.scrollBy(-200f, canBack = true, canForward = true) {}
        scroll.arrived(turned = null)
        scroll.offset shouldBe 0f
    }
})
