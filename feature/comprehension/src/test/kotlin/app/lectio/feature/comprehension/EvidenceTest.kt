package app.lectio.feature.comprehension

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * El tramo que enseña la corrección (docs/06 §2.2): se recorta sobre el **cuerpo del trozo** que se leyó,
 * que es el pasaje sobre el que valen los offsets de sus preguntas.
 */
class EvidenceTest : StringSpec({

    val passage = "La tubería del pozo sobresale del suelo porque el terreno se hunde con los años."

    "el tramo se lee sobre el pasaje que se pasa, tal cual y sin espacios de sobra" {
        evidenceOf(0, 40, passage) shouldBe "La tubería del pozo sobresale del suelo"
        evidenceOf(40, passage.length, passage) shouldBe "porque el terreno se hunde con los años."
    }

    "sin offsets, sin pasaje o con un tramo en blanco no hay evidencia que enseñar" {
        withClue("la idea principal y la trampa no citan nada") {
            evidenceOf(null, null, passage).shouldBeNull()
            evidenceOf(0, null, passage).shouldBeNull()
        }
        withClue("sin pasaje —no se pudo leer el trozo— la corrección se enseña sin evidencia") {
            evidenceOf(0, 40, null).shouldBeNull()
        }
        withClue("un tramo de solo espacios no es un pasaje") {
            evidenceOf(2, 3, "a   b").shouldBeNull()
        }
    }

    "un tramo que se sale del pasaje se recorta a lo que hay, no revienta" {
        evidenceOf(-5, 1_000, passage) shouldBe passage
    }
})
