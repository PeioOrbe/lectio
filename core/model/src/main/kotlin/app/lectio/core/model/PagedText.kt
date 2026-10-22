package app.lectio.core.model

/**
 * La letra de la lectura sobre página —el modo 1 y el modo 5—: la misma con que el modo 1 pinta desde
 * la fase 3, el cuerpo de texto de la app a 18 sp con un interlineado de 1,55. El modo 5 con una
 * fijación por renglón y guía 0 **es** lectura convencional con marcapasos (docs/07 §2.3), y eso solo
 * es cierto si la página es la misma.
 *
 * No son ajustes sino constantes del código, congeladas por construcción. Viven aquí, y no en el
 * lector, porque las necesitan dos sitios que tienen que decir lo mismo: el estilo con que el lector
 * pinta la página (`pagedTextStyle`, `:feature:reader`) y la configuración congelada de un paso sobre
 * página ([asPaged]), que desde la fase 6 escribe el dominio al planificar una sesión con plan, antes
 * de que ningún lector la abra.
 */
object PagedText {
    /** El tamaño de la letra, en sp. */
    const val FONT_SP: Int = 18

    /**
     * El interlineado, en em. Lo usa el estilo, y desde la v12 (fase 11, G588) la configuración congelada
     * lo guarda también ([asPaged]): antes de la v12 no se guardaba, y esas filas dicen «no se registró».
     */
    const val LINE_HEIGHT_EM: Double = 1.55

    /** El espaciado del cuerpo de texto de la app (0,5 sp a 18 sp) en em, que es como lo guarda la sesión. */
    const val LETTER_SPACING_EM: Float = 0.5f / FONT_SP

    /** La fuente: la página no sigue la de Ajustes, que es la del RSVP. */
    const val FONT_FAMILY: String = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT
}

/**
 * La configuración congelada de una lectura sobre página, con la letra que **de verdad** se usa: la de
 * [PagedText], no la del RSVP que traen los ajustes. Sin esto la sesión guardaría 34 sp de una página
 * pintada a 18, y la configuración congelada dejaría de describir lo que se vio (CLAUDE.md, regla 6).
 * La guía central tampoco existe sobre una página, ni las palabras por fijación del modo 4: las zonas
 * de una página las decide `fixationsPerLine`. Lo encontró la revisión de la fase 4.
 *
 * Desde la v12 (fase 11, G588) congela también el interlineado de la página y los tres de la página
 * rica a false: `pagedTextStyle` no justifica, no parte palabras y la página del modo 1 no anima su
 * paso, comprobado en el código al añadirlos. Si algún día lo hiciera, esto tiene que cambiar con él. Y
 * desde la v13, el desplazamiento continuo, también a false: la página de los modos 1 y 5 pasa página.
 *
 * Que cambiar cualquiera de estos campos en Ajustes no reabra una lectura sobre página depende de que
 * se comparen los dos snapshots ya pasados por aquí (`ReaderPresentation.reopensAfterSettings`). El
 * programa de niveles vuelve a poner **después** su guía y sus palabras por fijación
 * (`LevelPresentation.applyTo`, `:domain`): la sesión del programa guarda la palanca de su nivel
 * aunque la página no la mueva.
 */
fun SessionConfigSnapshot.asPaged(): SessionConfigSnapshot = copy(
    fontFamily = PagedText.FONT_FAMILY,
    fontSizeSp = PagedText.FONT_SP.toFloat(),
    letterSpacingEm = PagedText.LETTER_SPACING_EM,
    centerGuideVisible = false,
    wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
    lineHeightEm = PagedText.LINE_HEIGHT_EM.toFloat(),
    justified = false,
    hyphenated = false,
    pageTurnAnimated = false,
    continuousScroll = false,
)
