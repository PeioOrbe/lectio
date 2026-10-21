package app.lectio.core.model

/**
 * La configuración congelada de una sesión del **lector cómodo** ([ReadingMode.COMFORT], fase 11, G586 y
 * G588), con lo que la página cómoda **de verdad** pinta: el tema, la letra, el tamaño, el interlineado,
 * el justificado, los guiones, el desplazamiento continuo (v13) y la animación de [comfort], y el margen
 * [marginDp] ya resuelto por el lector. Es el paralelo de [asPaged] para la página de los modos 1 y 5, y
 * existe por lo mismo: sin esto la sesión guardaría la letra a 34 sp y el tema oscuro del RSVP de una
 * página pintada a 19 sp en sepia, y la configuración congelada dejaría de describir lo que se vio
 * (CLAUDE.md, regla 6). Que la sesión cómoda esté fuera de la medida no la exime: lo congelado es lo
 * pintado, y es lo que dirá dentro de dos años qué tenía delante quien leía.
 *
 * El margen llega resuelto y no como [ComfortMargins] porque lo que se pinta no siempre es el ajuste: en
 * una pantalla ancha el renglón lo limita el tope de caracteres (G618), y entonces el margen es otro.
 *
 * Lo que la página cómoda no tiene se congela apagado, y no como lo traigan los ajustes del RSVP: ni guía
 * central ni ORP, guía de zonas a [GuideLevel.NONE], una palabra por fijación, una columna, sin
 * marcapasos y sin espaciado entre letras. Lo demás —la temporización, los umbrales, la estrategia del
 * ORP— se queda como lo dejó [SessionConfigSnapshot.of]: no se usa, pero dice lo que la sesión *habría*
 * hecho con ello, igual que en cualquier otra sesión.
 *
 * Las teclas de volumen ([ComfortPreferences.volumeKeys]) no van: no cambian lo que se ve. La animación va
 * como [ComfortPreferences.animatesPageTurns] y no como el interruptor: en desplazamiento continuo no se pasa
 * ninguna página, y la sesión congela false aunque el interruptor siga encendido. [comfort] es el de los
 * ajustes ya pasados por `coherent()`; aquí no se acota nada.
 */
fun SessionConfigSnapshot.asComfort(
    comfort: ComfortPreferences,
    marginDp: Int,
): SessionConfigSnapshot = copy(
    fontFamily = comfort.font,
    fontSizeSp = comfort.fontSizeSp,
    letterSpacingEm = 0f,
    readerTheme = comfort.theme,
    textColorArgb = comfort.theme.textArgb,
    backgroundColorArgb = comfort.theme.backgroundArgb,
    anchorColorArgb = comfort.theme.anchorArgb,
    guideColorArgb = comfort.theme.guideArgb,
    horizontalMarginDp = marginDp,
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
    pageTurnAnimated = comfort.animatesPageTurns,
    continuousScroll = comfort.pageTurn == PageTurnMode.SCROLL,
)
