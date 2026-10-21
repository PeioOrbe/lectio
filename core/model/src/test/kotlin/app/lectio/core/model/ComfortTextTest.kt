package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * La configuración congelada de una sesión del lector cómodo ([asComfort], fase 11, G586 y G588): lo que
 * pinta la página cómoda y nada de lo que traen los ajustes del RSVP (CLAUDE.md, regla 6). La semilla de
 * los `checkAll` la fija `lectio.jvm.engine` para todo el módulo.
 */
class ComfortTextTest : StringSpec({
    val rsvp = SessionConfigSnapshot.of(
        UserPreferences(
            fontFamily = FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO,
            fontSizeSp = 34f,
            letterSpacingEm = 0.1f,
            readerTheme = ReaderTheme.DARK,
            horizontalMarginDp = 24,
            centerGuideVisible = true,
            orpEnabled = true,
            guideLevel = 3,
            wordsPerFixation = 3,
            columnCount = 2,
            pacerEnabled = true,
            pacerWpm = 300,
        ),
        lexiconId = "NONE",
        orpAbSeed = 7L,
    )

    "congela la letra, el tema con sus cuatro colores y el margen ya resuelto" {
        val comfort = ComfortPreferences(
            theme = ReaderTheme.SEPIA,
            font = FontFamilyId.LITERATA,
            fontSizeSp = 21f,
            lineHeightEm = 1.8f,
            justified = true,
            hyphenated = false,
            pageAnimation = true,
        )
        val frozen = rsvp.asComfort(comfort, marginDp = 31)
        frozen.fontFamily shouldBe FontFamilyId.LITERATA
        frozen.fontSizeSp shouldBe 21f
        frozen.letterSpacingEm shouldBe 0f
        frozen.readerTheme shouldBe ReaderTheme.SEPIA
        frozen.textColorArgb shouldBe ReaderTheme.SEPIA.textArgb
        frozen.backgroundColorArgb shouldBe ReaderTheme.SEPIA.backgroundArgb
        frozen.anchorColorArgb shouldBe ReaderTheme.SEPIA.anchorArgb
        frozen.guideColorArgb shouldBe ReaderTheme.SEPIA.guideArgb
        withClue("el margen es el que se pintó, no el del enum: en tableta lo fija el tope de renglón") {
            frozen.horizontalMarginDp shouldBe 31
        }
        frozen.lineHeightEm shouldBe 1.8f
        frozen.justified shouldBe true
        frozen.hyphenated shouldBe false
        frozen.pageTurnAnimated shouldBe true
        withClue("pasando página, que es lo de fábrica: no hay desplazamiento continuo") {
            frozen.continuousScroll shouldBe false
        }
    }

    // v13: el desplazamiento continuo se congela, y con él no hay paso de página que animar. Lo congelado es
    // lo pintado, así que la animación queda en false aunque el interruptor siga encendido.
    "en desplazamiento continuo congela true, y ningún paso de página animado" {
        val scrolling = ComfortPreferences(pageTurn = PageTurnMode.SCROLL, pageAnimation = true)
        val frozen = rsvp.asComfort(scrolling, marginDp = 26)
        frozen.continuousScroll shouldBe true
        frozen.pageTurnAnimated shouldBe false
        withClue("y el interruptor de la animación no cambia nada mientras no se pasa página") {
            rsvp.asComfort(scrolling.copy(pageAnimation = false), marginDp = 26) shouldBe frozen
        }
        withClue("de vuelta a pasar página, la animación vuelve a ser la del interruptor") {
            val pages = scrolling.copy(pageTurn = PageTurnMode.PAGES)
            rsvp.asComfort(pages, marginDp = 26).pageTurnAnimated shouldBe true
            rsvp.asComfort(pages.copy(pageAnimation = false), marginDp = 26).pageTurnAnimated shouldBe false
        }
    }

    "lo que la página cómoda no tiene se congela apagado, no como lo traiga el RSVP" {
        val frozen = rsvp.asComfort(ComfortPreferences(), marginDp = ComfortMargins.MEDIUM.dp)
        frozen.centerGuideVisible shouldBe false
        frozen.orpEnabled shouldBe false
        frozen.guideLevel shouldBe GuideLevel.NONE.level
        frozen.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
        frozen.columnCount shouldBe 1
        frozen.pacerEnabled shouldBe false
        frozen.pacerWpm.shouldBeNull()
    }

    "lo que no se pinta se queda como lo dejó el RSVP, y aplicarla dos veces da lo mismo" {
        val comfort = ComfortPreferences()
        val frozen = rsvp.asComfort(comfort, marginDp = 26)
        frozen shouldBe rsvp.copy(
            fontFamily = comfort.font,
            fontSizeSp = comfort.fontSizeSp,
            letterSpacingEm = 0f,
            readerTheme = comfort.theme,
            textColorArgb = comfort.theme.textArgb,
            backgroundColorArgb = comfort.theme.backgroundArgb,
            anchorColorArgb = comfort.theme.anchorArgb,
            guideColorArgb = comfort.theme.guideArgb,
            horizontalMarginDp = 26,
            centerGuideVisible = false,
            orpEnabled = false,
            guideLevel = GuideLevel.NONE.level,
            wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
            columnCount = 1,
            pacerEnabled = false,
            pacerWpm = null,
            lineHeightEm = comfort.lineHeightEm,
            justified = comfort.justified,
            hyphenated = comfort.hyphenated,
            pageTurnAnimated = comfort.pageAnimation,
            continuousScroll = false,
        )
        frozen.asComfort(comfort, marginDp = 26) shouldBe frozen
        withClue("la temporización y la semilla del ORP no se tocan: dicen lo que la sesión habría hecho") {
            frozen.timingMode shouldBe rsvp.timingMode
            frozen.orpAbSeed shouldBe 7L
            frozen.orpStrategyId shouldBe rsvp.orpStrategyId
        }
    }

    // La propiedad entera: dos ajustes del RSVP cualesquiera dan la misma página cómoda congelada. Si un
    // campo de apariencia se escapara de asComfort, la sesión cómoda guardaría el del RSVP.
    "la apariencia congelada depende solo de los ajustes cómodos y del margen, nunca de los del RSVP" {
        checkAll(RSVP_PREFS, RSVP_PREFS, COMFORT, Arb.int(0..120)) { a, b, comfort, margin ->
            val left = SessionConfigSnapshot.of(a, "NONE", null).asComfort(comfort, margin)
            val right = SessionConfigSnapshot.of(b, "NONE", null).asComfort(comfort, margin)
            left.appearance() shouldBe right.appearance()
        }
    }

    // Las teclas de volumen pasan página: no cambian lo que se ve, así que no van a la sesión (G586).
    "las teclas de volumen no cambian la configuración congelada" {
        checkAll(COMFORT) { comfort ->
            rsvp.asComfort(comfort.copy(volumeKeys = true), 26) shouldBe
                rsvp.asComfort(comfort.copy(volumeKeys = false), 26)
        }
    }
})

/** Los campos de apariencia y de página del snapshot, los que una sesión cómoda tiene que fijar ella. */
private fun SessionConfigSnapshot.appearance(): List<Any?> = listOf(
    fontFamily,
    fontSizeSp,
    letterSpacingEm,
    readerTheme,
    textColorArgb,
    backgroundColorArgb,
    anchorColorArgb,
    guideColorArgb,
    horizontalMarginDp,
    centerGuideVisible,
    columnCount,
    pacerEnabled,
    pacerWpm,
    orpEnabled,
    guideLevel,
    wordsPerFixation,
    lineHeightEm,
    justified,
    hyphenated,
    pageTurnAnimated,
    continuousScroll,
)

private val RSVP_PREFS: Arb<UserPreferences> = arbitrary { rs ->
    val random = rs.random
    UserPreferences(
        fontFamily = listOf(
            FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT,
            FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO,
            FontFamilyId.SYSTEM,
        ).random(random),
        fontSizeSp = random.nextInt(18, 60).toFloat(),
        letterSpacingEm = random.nextInt(0, 20) / 100f,
        readerTheme = ReaderTheme.entries.random(random),
        horizontalMarginDp = random.nextInt(0, 64),
        centerGuideVisible = random.nextBoolean(),
        orpEnabled = random.nextBoolean(),
        guideLevel = random.nextInt(GuideLevel.MIN_LEVEL, GuideLevel.MAX_LEVEL + 1),
        wordsPerFixation = random.nextInt(1, FixationLimits.MAX_WORDS_PER_FIXATION + 1),
        columnCount = random.nextInt(1, 3),
        pacerEnabled = random.nextBoolean(),
        pacerWpm = if (random.nextBoolean()) random.nextInt(100, 900) else null,
    )
}

private val COMFORT: Arb<ComfortPreferences> = arbitrary { rs ->
    val random = rs.random
    ComfortPreferences(
        theme = ReaderTheme.entries.random(random),
        font = ComfortLimits.FONTS.random(random),
        fontSizeSp = random.nextInt(14, 33).toFloat(),
        lineHeightEm = ComfortLimits.LINE_HEIGHTS.random(random),
        margins = ComfortMargins.entries.random(random),
        justified = random.nextBoolean(),
        hyphenated = random.nextBoolean(),
        pageTurn = PageTurnMode.entries.random(random),
        pageAnimation = random.nextBoolean(),
        volumeKeys = random.nextBoolean(),
    )
}
