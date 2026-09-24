package app.lectio.core.model

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * La configuración congelada de una lectura sobre página ([asPaged]): la letra de [PagedText] y no la
 * de Ajustes, sin guía central y con una palabra por fijación; lo demás, tal cual. La usan el lector y,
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

    "no toca nada más, y aplicarla dos veces da lo mismo" {
        val paged = rsvp.asPaged()
        paged shouldBe rsvp.copy(
            fontFamily = paged.fontFamily,
            fontSizeSp = paged.fontSizeSp,
            letterSpacingEm = paged.letterSpacingEm,
            centerGuideVisible = false,
            wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
        )
        paged.asPaged() shouldBe paged
    }
})
