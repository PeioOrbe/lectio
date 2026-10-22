package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

/**
 * Los ajustes del lector cómodo y la carpeta vigilada (fase 11, G589, G590 y G615): sus valores de
 * fábrica y lo que hace [coherent] con ellos —acotar el tamaño, llevar el interlineado al ofrecido más
 * cercano y devolver una letra que no se ofrece a Literata—. La semilla de los `checkAll` la fija
 * `lectio.jvm.engine` para todo el módulo.
 */
class ComfortPreferencesTest : StringSpec({
    "de fábrica: sepia, Literata a 19 sp, interlineado 1,6, margen medio, justificado, guiones y animación" {
        val comfort = UserPreferences().comfort
        comfort.theme shouldBe ReaderTheme.SEPIA
        comfort.font shouldBe FontFamilyId.LITERATA
        comfort.fontSizeSp shouldBe 19f
        comfort.lineHeightEm shouldBe 1.6f
        comfort.margins shouldBe ComfortMargins.MEDIUM
        comfort.justified shouldBe true
        comfort.hyphenated shouldBe true
        comfort.pageAnimation shouldBe true
        comfort.volumeKeys shouldBe false
        withClue("y se pasa página: el desplazamiento continuo hay que elegirlo") {
            comfort.pageTurn shouldBe PageTurnMode.PAGES
        }
        withClue("los valores de fábrica ya son coherentes") {
            UserPreferences().coherent() shouldBe UserPreferences()
        }
    }

    "sin carpeta vigilada y sin nada visto de fábrica, y coherent() los deja tal cual" {
        val prefs = UserPreferences()
        prefs.watchedFolderUri shouldBe ""
        prefs.watchedFolderSeen shouldBe emptySet()
        val watched = UserPreferences(
            watchedFolderUri = "content://com.android.externalstorage.documents/tree/primary%3ALibros",
            watchedFolderSeen = setOf("primary:Libros/Ñandú — cuentos.epub", "primary:Libros/notas.md"),
        )
        watched.coherent() shouldBe watched
    }

    "los márgenes son 16, 26 y 40 dp, de más estrecho a más ancho" {
        ComfortMargins.entries.map { it.name to it.dp } shouldContainExactly listOf(
            "NARROW" to 16,
            "MEDIUM" to 26,
            "WIDE" to 40,
        )
    }

    "se ofrecen tres letras, Literata la primera, y la mono del RSVP no" {
        ComfortLimits.FONTS shouldContainExactly listOf(
            FontFamilyId.LITERATA,
            FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT,
            FontFamilyId.SYSTEM,
        )
        ComfortLimits.FONTS shouldNotContain FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO
        FontFamilyId.LITERATA shouldBe "LITERATA"
        ComfortLimits.LINE_HEIGHTS shouldContainExactly listOf(1.4f, 1.6f, 1.8f)
    }

    // El identificador se guarda en el Proto y en la sesión: el panel «Aa» enseñaría una opción y la sesión
    // congelaría otra si una desconocida pasara.
    "una letra que el lector cómodo no ofrece vuelve a Literata, y una ofrecida se queda" {
        listOf("", "literata", "ATKINSON_HYPERLEGIBLE_MONO", "GEORGIA", "UNKNOWN").forEach { raw ->
            withClue(raw) { coherentComfort(ComfortPreferences(font = raw)).font shouldBe FontFamilyId.LITERATA }
        }
        ComfortLimits.FONTS.forEach { offered ->
            withClue(offered) { coherentComfort(ComfortPreferences(font = offered)).font shouldBe offered }
        }
    }

    "el tamaño se acota a 14–32 sp en pasos de 1, y un tamaño que no es un número vuelve a 19" {
        // pedido -> el que queda
        listOf(
            19f to 19f,
            14f to 14f,
            32f to 32f,
            13.9f to 14f,
            0f to 14f,
            -5f to 14f,
            32.4f to 32f,
            99f to 32f,
            19.4f to 19f,
            19.6f to 20f,
            Float.POSITIVE_INFINITY to 32f,
            Float.NEGATIVE_INFINITY to 14f,
            Float.NaN to 19f,
        ).forEach { (asked, expected) ->
            withClue(asked) { coherentComfort(ComfortPreferences(fontSizeSp = asked)).fontSizeSp shouldBe expected }
        }
    }

    "el interlineado va al ofrecido más cercano, y uno que no es un número vuelve a 1,6" {
        listOf(
            1.6f to 1.6f,
            1.4f to 1.4f,
            1.8f to 1.8f,
            1.55f to 1.6f,
            1.3f to 1.4f,
            0f to 1.4f,
            1.75f to 1.8f,
            3f to 1.8f,
            Float.POSITIVE_INFINITY to 1.8f,
            Float.NEGATIVE_INFINITY to 1.4f,
            Float.NaN to 1.6f,
        ).forEach { (asked, expected) ->
            withClue(asked) { coherentComfort(ComfortPreferences(lineHeightEm = asked)).lineHeightEm shouldBe expected }
        }
    }

    "cualquier ajuste cómodo queda en lo que se ofrece, y volver a recortar no cambia nada" {
        val fonts = Arb.choice(Arb.of(ComfortLimits.FONTS + "GEORGIA" + ""), Arb.string(0..12))
        checkAll(fonts, Arb.float(), Arb.float()) { font, size, lineHeight ->
            val c = UserPreferences(
                comfort = ComfortPreferences(font = font, fontSizeSp = size, lineHeightEm = lineHeight),
            ).coherent()
            withClue("$font, $size, $lineHeight") {
                ComfortLimits.FONTS shouldContain c.comfort.font
                (c.comfort.fontSizeSp in ComfortLimits.MIN_FONT_SP..ComfortLimits.MAX_FONT_SP) shouldBe true
                (c.comfort.fontSizeSp % ComfortLimits.FONT_STEP_SP) shouldBe 0f
                ComfortLimits.LINE_HEIGHTS shouldContain c.comfort.lineHeightEm
                c.coherent() shouldBe c
            }
        }
    }

    // El tema, los márgenes y los interruptores no tienen nada que acotar: pasan tal cual.
    "coherent() no toca el tema, los márgenes ni los interruptores" {
        ReaderTheme.entries.forEach { theme ->
            ComfortMargins.entries.forEach { margins ->
                val comfort = ComfortPreferences(
                    theme = theme,
                    margins = margins,
                    justified = false,
                    hyphenated = false,
                    pageTurn = PageTurnMode.SCROLL,
                    pageAnimation = false,
                    volumeKeys = true,
                )
                withClue("$theme, $margins") {
                    UserPreferences(comfort = comfort).coherent().comfort shouldBe comfort
                }
            }
        }
    }
})

/** Los ajustes cómodos [comfort] tal como los deja [coherent], que es el único camino por el que pasan. */
private fun coherentComfort(comfort: ComfortPreferences): ComfortPreferences =
    UserPreferences(comfort = comfort).coherent().comfort
