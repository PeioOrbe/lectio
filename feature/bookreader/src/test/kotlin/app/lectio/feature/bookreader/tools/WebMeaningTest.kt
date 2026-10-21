package app.lectio.feature.bookreader.tools

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** La búsqueda del significado en Google: «define:» y lo seleccionado, en una sola línea y codificado. */
class WebMeaningTest : StringSpec({
    "una palabra va con define: delante" {
        WebMeaning.urlOf("adarga") shouldBe "https://www.google.com/search?q=define%3Aadarga"
    }

    "los blancos seguidos, saltos de renglón incluidos, son un espacio, y las tildes y la eñe se codifican" {
        WebMeaning.urlOf("  rocín\n flaco ") shouldBe "https://www.google.com/search?q=define%3Aroc%C3%ADn+flaco"
        WebMeaning.urlOf("niño") shouldBe "https://www.google.com/search?q=define%3Ani%C3%B1o"
    }
})
