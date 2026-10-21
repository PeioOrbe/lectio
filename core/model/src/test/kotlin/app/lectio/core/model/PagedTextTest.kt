package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * La configuración congelada de una lectura sobre página ([asPaged]): la letra de [PagedText] y no la
 * de Ajustes, sin guía central y con una palabra por fijación, y desde la v12 su interlineado y la página
 * sin justificar, sin guiones y sin animación; lo demás, tal cual. La usan el lector y,
 * desde la fase 6, el plan de una sesión con plan, así que los números tienen que ser los de la página.
 */
class PagedTextTest : StringSpec({
    val rsvp = SessionConfigSnapshot.of(
        UserPreferences(
            fontFamily = FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO,
            fontSizeSp = 34f,
            letterSpacingEm = 0.1f,
            centerGuideVisible = true,
            wordsPerFixation = 3,
        ),
        lexiconId = "NONE",
        orpAbSeed = null,
    )

    "sobre la página la letra es la de la página, sin guía central ni palabras por fijación" {
        val paged = rsvp.asPaged()
        paged.fontFamily shouldBe FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT
        paged.fontSizeSp shouldBe 18f
        paged.letterSpacingEm shouldBe 0.5f / 18
        paged.centerGuideVisible shouldBe false
        paged.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
    }

    // v12 (fase 11, G588): el interlineado de la página se guarda, y la página no justifica, no parte
    // palabras ni anima su paso (pagedTextStyle, :feature:reader). Sin esto una lectura del modo 1
    // quedaría con el 1,3 de la palabra del RSVP, que no es lo que se pintó.
    "sobre la página el interlineado es el de la página, y ni justifica ni corta ni anima" {
        val paged = rsvp.asPaged()
        paged.lineHeightEm shouldBe 1.55f
        paged.lineHeightEm shouldBe PagedText.LINE_HEIGHT_EM.toFloat()
        paged.justified shouldBe false
        paged.hyphenated shouldBe false
        paged.pageTurnAnimated shouldBe false
        withClue("y desde la v13, la página de los modos 1 y 5 pasa página: no desplaza el texto") {
            paged.continuousScroll shouldBe false
        }
    }

    "no toca nada más, y aplicarla dos veces da lo mismo" {
        val paged = rsvp.asPaged()
        paged shouldBe rsvp.copy(
            fontFamily = paged.fontFamily,
            fontSizeSp = paged.fontSizeSp,
            letterSpacingEm = paged.letterSpacingEm,
            centerGuideVisible = false,
            wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
            lineHeightEm = PagedText.LINE_HEIGHT_EM.toFloat(),
            justified = false,
            hyphenated = false,
            pageTurnAnimated = false,
            continuousScroll = false,
        )
        paged.asPaged() shouldBe paged
    }

    // Una sesión cómoda que se congelara con asPaged encima perdería su letra: el orden importa, y la
    // de la página no hereda nada de la cómoda que no sea suyo.
    "una configuración cómoda pasada por la página vuelve a la letra y al interlineado de la página" {
        val comfort = ComfortPreferences(
            lineHeightEm = 1.8f,
            justified = true,
            hyphenated = true,
            pageTurn = PageTurnMode.SCROLL,
        )
        val paged = rsvp.asComfort(comfort, marginDp = 40).asPaged()
        paged.fontFamily shouldBe PagedText.FONT_FAMILY
        paged.lineHeightEm shouldBe PagedText.LINE_HEIGHT_EM.toFloat()
        paged.justified shouldBe false
        paged.hyphenated shouldBe false
        paged.pageTurnAnimated shouldBe false
        paged.continuousScroll shouldBe false
    }
})
