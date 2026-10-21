package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.serialization.json.Json

/**
 * Lo que [SessionConfigSnapshot.of] congela de la página desde la v12 (fase 11, G588): lo que pinta el
 * RSVP, que no son ajustes sino constantes del código, y de la v13 el desplazamiento continuo. Y que los
 * cinco campos viajan en el volcado con sus valores, también el centinela y los nulos de una fila anterior.
 */
class SessionConfigSnapshotTest : StringSpec({
    // La palabra del RSVP se pinta a tamaño × 1,3 (`readerTextStyle`, :feature:reader); una palabra sola
    // no se justifica, no se parte, no pasa página y no se desplaza.
    "el RSVP congela su interlineado de 1,3 y los cuatro de la página a false" {
        val snapshot = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "NONE", orpAbSeed = null)
        snapshot.lineHeightEm shouldBe 1.3f
        snapshot.lineHeightEm shouldBe RsvpText.LINE_HEIGHT_EM
        snapshot.justified shouldBe false
        snapshot.hyphenated shouldBe false
        snapshot.pageTurnAnimated shouldBe false
        snapshot.continuousScroll shouldBe false
    }

    // Los ajustes del lector cómodo no son los del RSVP: que el lector elija interlineado, justificado o
    // guiones para leer en páginas no cambia lo que congela una sesión de entrenamiento.
    "los ajustes del lector cómodo no tocan lo que congela el RSVP" {
        val comfort = ComfortPreferences(
            lineHeightEm = 1.8f,
            justified = true,
            hyphenated = true,
            pageAnimation = true,
            pageTurn = PageTurnMode.SCROLL,
            fontSizeSp = 28f,
            theme = ReaderTheme.LIGHT,
        )
        val plain = SessionConfigSnapshot.of(UserPreferences(), "NONE", null)
        SessionConfigSnapshot.of(UserPreferences(comfort = comfort), "NONE", null) shouldBe plain
    }

    // Una fila de antes de la v12 dice «no se registró», y eso no es el 1,3 ni un false: -1 y null.
    "el centinela del interlineado es -1 y no un interlineado posible" {
        SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED shouldBe -1f
        listOf(RsvpText.LINE_HEIGHT_EM, PagedText.LINE_HEIGHT_EM.toFloat())
            .plus(ComfortLimits.LINE_HEIGHTS)
            .forEach { offered -> withClue(offered) { (offered > 0f) shouldBe true } }
    }

    "los cuatro de la v12 y el de la v13 van y vuelven por el volcado, también los de una fila anterior" {
        val dump = Json { encodeDefaults = true }
        val fresh = SessionConfigSnapshot.of(UserPreferences(), "NONE", null)
        val old = fresh.copy(
            lineHeightEm = SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED,
            justified = null,
            hyphenated = null,
            pageTurnAnimated = null,
            continuousScroll = null,
        )
        val beforeV13 = fresh.copy(continuousScroll = null)
        val paging = fresh.asComfort(ComfortPreferences(), marginDp = 26)
        val scrolling = fresh.asComfort(ComfortPreferences(pageTurn = PageTurnMode.SCROLL), marginDp = 26)
        listOf(fresh, old, beforeV13, paging, scrolling).forEach { snapshot ->
            val encoded = dump.encodeToString(SessionConfigSnapshot.serializer(), snapshot)
            withClue(encoded) {
                dump.decodeFromString(SessionConfigSnapshot.serializer(), encoded) shouldBe snapshot
            }
        }
        val encodedOld = dump.encodeToString(SessionConfigSnapshot.serializer(), old)
        withClue("los nulos se escriben como nulos: no hay valor por defecto que los sustituya al leer") {
            encodedOld shouldContain "\"justified\":null"
            encodedOld shouldContain "\"hyphenated\":null"
            encodedOld shouldContain "\"pageTurnAnimated\":null"
            encodedOld shouldContain "\"continuousScroll\":null"
            encodedOld shouldContain "\"lineHeightEm\":-1.0"
        }
    }
})
