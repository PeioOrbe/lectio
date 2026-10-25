package app.lectio.core.model

import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Los ajustes del usuario (docs/03 §3), en Kotlin puro. `:core:datastore` los guarda en
 * `UserSettings` (Proto) y los traduce a esta clase; los valores por defecto viven aquí, una sola
 * vez, y un test de `:domain` comprueba que coinciden con los de los motores.
 *
 * Lo que afecta a la presentación viaja congelado en [SessionConfigSnapshot] (CLAUDE.md, regla 6).
 * Añadidos de la fase 1 a docs/03 §3: `numberExtraMillis` (docs/10 §46d), los parámetros de la
 * estrategia ORP configurable y el par A/B (hueco G4), el tema del lector (G4), las teclas de
 * volumen (§100b), la vibración (§101b) y el marcapasos, que docs/03 §2.3 ya congelaba.
 * Añadido de la fase 2: el tamaño del trozo de entrenamiento (docs/10 §68d), que no se congela.
 * Añadidos de la fase 7: los cuatro de la retención diferida, que tampoco se congelan y explican en
 * su propio KDoc por qué no. Añadidos de la fase 9: los cuatro del modelo del PC (docs/10 §145–§148),
 * que tampoco se congelan, por lo que dice el KDoc de [remoteLlmServerUrl]. Añadidos de la fase 11: los
 * del lector cómodo ([comfort]), que la sesión cómoda congela con [asComfort] salvo las teclas de
 * volumen, y la carpeta vigilada, que no se congela.
 */
data class UserPreferences(
    // --- velocidad (docs/10 §33b, §34b, §35b) ---
    val minWpm: Int = 100,
    val maxWpm: Int = 900,
    val wpmStep: Int = 25,
    /** Sin valor en la especificación: 250 WPM, cerca de la media adulta, hasta que haya línea base. */
    val defaultWpm: Int = 250,
    // --- temporización (docs/04 §2.2) ---
    val timingMode: TimingModeId = TimingModeId.NATURAL,
    val minWordMillis: Int = 60,
    val maxWordFactor: Double = 3.0,
    val lengthWeight: Double = 0.35,
    val referenceChars: Double = 5.0,
    val syllableWeight: Double = 0.15,
    val commaExtraMillis: Int = 30,
    val semicolonExtraMillis: Int = 60,
    val periodExtraMillis: Int = 100,
    val paragraphExtraMillis: Int = 200,
    val rareWordExtraMillis: Int = 25,
    /** docs/10 §46d; 50 ms es una conjetura aprobada el 18-09-2026. */
    val numberExtraMillis: Int = 50,
    val sentenceInitialFactor: Double = 1.05,
    // --- ORP (docs/10 §40c, §41b, §42b) ---
    val orpEnabled: Boolean = false,
    val orpStrategyId: String = "PROPORTIONAL",
    val orpProportion: Double = 0.35,
    val orpCustomOffset: Int = 0,
    val orpCustomMaxIndex: Int = 5,
    val orpAbStrategyA: String = "PROPORTIONAL",
    val orpAbStrategyB: String = "GEOMETRIC",
    /** Guías verticales arriba y abajo del ancla (§42b); sin ORP no se dibujan (docs/07 §2.1). */
    val centerGuideVisible: Boolean = true,
    // --- agrupación: fase 4, aquí solo para que la sesión los congele ---
    val wordsPerFixation: Int = 1,
    val chunkingStrategyId: String = ChunkingDefaults.STRATEGY_DP_V1,
    val chunkTimingId: String = ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR,
    val chunkFixedCostMillis: Int = 80,
    val fixationsPerLine: Int = 3,
    val guideLevel: Int = 3,
    // --- apariencia (docs/07 §1.2) ---
    /** Atkinson Hyperlegible Next (§109a), empaquetada el 19-09-2026. */
    val fontFamily: String = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT,
    val fontSizeSp: Float = 34f,
    val letterSpacingEm: Float = 0f,
    val horizontalMarginDp: Int = 24,
    val readerTheme: ReaderTheme = ReaderTheme.DARK,
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val columnCount: Int = 1,
    val pacerEnabled: Boolean = false,
    val pacerWpm: Int? = null,
    // --- controles (docs/10 §100b, §101b) ---
    val volumeKeysAdjustWpm: Boolean = false,
    val hapticsEnabled: Boolean = true,
    // --- entrenamiento (docs/03 §3, docs/06 §6) ---
    val sessionMinutes: Int = 27,
    val comprehensionTarget: Double = 0.85,
    val comprehensionIncreaseThreshold: Double = 0.90,
    val comprehensionDecreaseThreshold: Double = 0.80,
    val increasePercent: Double = 0.05,
    val decreasePercent: Double = 0.075,
    val sessionsBeforeIncrease: Int = 3,
    /** La fórmula de velocidad efectiva está sin decidir (docs/10 §122, 🟠, fase 3). */
    /**
     * La fórmula de la velocidad efectiva (docs/04 §7.2, docs/10 §122d): `chance_corrected_v1`
     * por defecto y `thresholded_v1` disponible en Ajustes. Cada sesión congela cuál usó, así que
     * cambiarla recalcula el histórico en vez de invalidarlo. `"NONE"` es lo que guarda una sesión
     * sin comprensión medida, no un valor de este ajuste.
     */
    val scoreFormulaId: String = "chance_corrected_v1",
    /**
     * Ítems que puntúan por bloque de entrenamiento (docs/10 §77d). Una medida comparable —línea
     * base, transferencia o experimento— usa 10–12, que son los dos conjuntos del mismo texto,
     * y no sale de aquí.
     */
    val questionsPerBlock: Int = 6,
    /**
     * Opciones por pregunta (docs/10 §75b). Es la *k* de la corrección por azar de docs/04 §7.1,
     * así que se congela en la sesión: sin ella, un porcentaje corregido de hace meses no se
     * puede volver a calcular.
     */
    val optionCount: Int = 4,
    val questionTypeWeights: Map<QuestionType, Double> = QuestionType.entries.associateWith { it.defaultWeight },
    // --- trozos de entrenamiento (docs/10 §68d y §69b, docs/05 §5) ---
    /**
     * Palabras mínimas de un trozo al trocear un texto; 400–600 por defecto (§68b, unos 90 s a
     * 400 WPM). No va a [SessionConfigSnapshot]: no cambia la presentación, y cada segmento guarda
     * sus palabras (`text_segment.wordCount`), que es lo que el análisis necesita de un trozo. Un
     * cambio aquí vale para los textos que se trocean después, y para volver a trocear uno que aún
     * no tiene ningún trozo leído. Uno con trozos leídos conserva los suyos (`TextDao.replaceSegments`
     * se niega): sus sesiones apuntan a ellos, y borrarlos se llevaría esas palabras.
     */
    val chunkMinWords: Int = 400,
    /** Palabras máximas de un trozo; solo las supera una frase que no se puede partir (§69b). */
    val chunkMaxWords: Int = 600,
    // --- ejercicios y sesiones de entrenamiento (fase 6, docs/07 §9) ---
    /**
     * La distancia de los ojos a la pantalla, en centímetros, introducida a mano (docs/10 §115: la
     * cámara frontal espera a la fase 10). Con ella el campo visual pasa de grados a milímetros
     * (docs/04 §8). [EyeDistanceLimits.NOT_ENTERED] mientras no se haya dicho: no hay una distancia
     * por defecto que no sea inventada. No va a [SessionConfigSnapshot]: no cambia cómo se presenta
     * un texto, y cada resultado de campo visual guarda la suya (`drill_result.eyeDistanceCm`).
     */
    val eyeDistanceCm: Int = EyeDistanceLimits.NOT_ENTERED,
    /**
     * La sesión que «Entrenar» ofrece primero: la completa o la corta (docs/07 §7.1–7.2; decidido al
     * abrir la fase 6). Solo [SessionPlanKind.FULL] o [SessionPlanKind.SHORT]; [coherent] corrige
     * cualquier otro. No va a [SessionConfigSnapshot]: la sesión guarda su propio `planKind`.
     */
    val defaultSessionKind: SessionPlanKind = SessionPlanKind.FULL,
    /**
     * El texto con que «Entrenar» prefiere entrenar, elegido en su menú; null es «sin elegir», y entonces los
     * pasos leen el de «Seguir leyendo» como siempre (`PlanTrainingSession`, «El libro elegido»). Es una
     * preferencia y no una condición: lo que ese texto no pueda dar lo leen otros. Un id que ya no es
     * candidato —terminado, quitado o reservado— vale lo mismo que null. No va a [SessionConfigSnapshot]: no
     * cambia cómo se presenta un texto, y cada paso ya guarda el texto y el trozo que leyó.
     */
    val trainingTextId: String? = null,
    /**
     * Si los pasos de lectura de «Entrenar» miran **primero los textos del corpus** —los doce del MVP y los
     * trece de Wikipedia— y después los propios (G934). Apagado, el orden de siempre: los propios antes,
     * para no gastar el corpus en entrenar (`PlanTrainingSession`). Encendido, cada texto del corpus, que es
     * de un solo trozo, lee un paso —las fijaciones, los grupos, el del nivel—, y el par de la completa
     * sigue en un texto con dos trozos seguidos. El libro elegido ([trainingTextId]) va antes que los dos
     * órdenes. Un texto del corpus leído al entrenar deja de servir para una medida comparable (docs/06
     * §2.4). No va a [SessionConfigSnapshot]: no cambia cómo se presenta un texto, y cada paso ya guarda el
     * texto y el trozo que leyó.
     */
    val trainingCorpusFirst: Boolean = false,
    // --- retención diferida (fase 7, docs/06 §7, docs/10 §93c, §94b, §96d y §141b) ---
    /**
     * Si se programan las sondas de retención **diferidas**: la de 24 h y la de 7 días, las dos que
     * salen de la sesión y llevan notificación (docs/06 §7). La inmediata y la de 10 minutos ocurren
     * dentro de la sesión y este interruptor no las toca.
     *
     * Activado al instalar: las cuatro ventanas son el diseño decidido (docs/10 §93c) y Ajustes tiene
     * que servir sin entrar nunca (docs/07 §9). Lo que no viene puesto es la **hora del aviso**
     * ([deferredRetentionNotificationHour]), así que de fábrica la sonda espera a que abras la app y no
     * interrumpe; el aviso sale solo si esto está activado (docs/10 §141b).
     *
     * Apagarlo no convierte en fallo ninguna sonda pendiente: sin responder queda con
     * `completedAt = null`, que es «sin responder» y no un cero (docs/10 §96b y P1).
     *
     * **No va a [SessionConfigSnapshot]**, y está pensado y descartado, no olvidado (CLAUDE.md, regla
     * 6). El snapshot congela lo que cambia **cómo se presenta un texto**, y el precedente exacto es el
     * de la fase 6 en docs/07 §8.3: la sesión de entrenamiento y la distancia a la pantalla tampoco van.
     * Esto no presenta nada; decide si **después** se vuelve a medir. Y lo que hace falta para leer esa
     * medida dos años después ya está en la medida: cada fila de `retention_probe` guarda su ventana, su
     * `scheduledFor` y su `completedAt`, el retraso sale de esa diferencia y no del nominal (docs/06 §7),
     * y el plazo nominal de cada ventana vive en `:engine:metrics`, no en un ajuste.
     */
    val deferredRetentionEnabled: Boolean = true,
    /**
     * La hora local a la que avisa la sonda diferida (docs/10 §94b), de
     * [DeferredRetentionLimits.MIN_HOUR] a [DeferredRetentionLimits.MAX_HOUR]. `null` = **sin aviso**, y
     * es el valor de fábrica: «por defecto no hay ninguna».
     *
     * Es una hora de reloj de pared, no un instante: cambiar de zona horaria mueve el aviso y **nunca**
     * la cita de la sonda, que es un instante absoluto (`retention_probe.scheduledFor`). Tampoco va al
     * snapshot, por lo mismo que [deferredRetentionEnabled].
     *
     * [coherent] deja en `null` cualquier hora fuera del intervalo: quedarse sin aviso es honesto, y una
     * hora inventada avisaría a una hora que nadie eligió.
     */
    val deferredRetentionNotificationHour: Int? = null,
    /**
     * Cuándo **la app** apagó sola las sondas diferidas, tras tres omisiones seguidas (docs/10 §96d).
     * `null` = no lo ha hecho, y entonces, si están apagadas, las apagó el lector.
     *
     * La diferencia es el motivo de que este campo exista: §96d pide que la desactivación «deje
     * constancia en Ajustes, para que no desaparezca en silencio», y una constancia que no distingue
     * quién apagó no dice nada. No es una medida ni entra en ninguna cifra: es la fecha de un acto de la
     * app. [coherent] la borra si las sondas están encendidas, porque entonces sería falsa.
     */
    val deferredRetentionAutoDisabledAt: Instant? = null,
    /**
     * Desde qué instante cuentan las omisiones que pueden volver a apagar las sondas (docs/10 §96d). Lo
     * estampa [withDeferredRetentionProbes] cuando el lector las vuelve a encender; `null` es «desde el
     * principio», el valor de fábrica.
     *
     * Sin este dato, volver a encenderlas no serviría de nada: la racha de tres se deriva de las filas
     * de `retention_probe` que ya están escritas, seguiría valiendo tres y se apagarían otra vez en la
     * siguiente sonda. No hace falta ninguna columna nueva en la base —las omisiones se siguen contando
     * de esas filas—: esto solo dice desde dónde se miran.
     */
    val deferredRetentionSkipsCountedFrom: Instant? = null,
    // --- privacidad y avanzado ---
    val remoteLlmEnabled: Boolean = false,
    /**
     * La dirección del servidor de Ollama en el PC (fase 9, docs/10 §146d), tal como la deja [coherent]:
     * la [RemoteEndpoint.baseUrl] si se entiende, y lo escrito, recortado, si no, para que Ajustes enseñe
     * lo que se escribió y diga por qué no vale. `""` = sin servidor, que es el valor de fábrica: no hay
     * una dirección por defecto que no sea inventada, y `10.0.2.2` solo sirve desde el emulador.
     *
     * **Ningún ajuste del modelo del PC va a [SessionConfigSnapshot]** —ni el interruptor ni estos
     * cuatro—, y está pensado (CLAUDE.md, regla 6): no cambian cómo se presenta ninguna sesión, solo
     * deciden quién escribe las preguntas del libro. La procedencia queda congelada donde se usa: el
     * modelo y la versión del prompt en cada fila de `text_summary` ([TextSummaryRecord]), y el modelo en
     * el `generatorVersion` de cada conjunto de preguntas.
     */
    val remoteLlmServerUrl: String = "",
    /** El nombre del modelo en Ollama. En blanco, [coherent] lo devuelve a [RemoteModelDefaults.MODEL]. */
    val remoteLlmModel: String = RemoteModelDefaults.MODEL,
    /**
     * El servidor al que se **confirmó** el envío en el aviso de docs/10 §147b, como
     * [RemoteEndpoint.authority] (`192.168.1.20:11434`); `""` = ninguno. Si no coincide con el de
     * [remoteLlmServerUrl] no se envía nada (`RemoteModelAccess.NOT_CONFIRMED`): el aviso se confirma al
     * activar la función y cada vez que cambia la dirección, así que un consentimiento vale para un
     * servidor y no para cualquiera.
     *
     * [coherent] lo borra al apagar la función: volver a encenderla vuelve a pedir el aviso.
     */
    val remoteLlmAcceptedHost: String = "",
    /**
     * Desde cuándo está encendida la función: el instante en que se confirmó el aviso **partiendo de
     * apagada** ([withRemoteModelConfirmed]). Cambiar de dirección con la función encendida vuelve a pedir
     * el aviso y no lo mueve. `null` = apagada, o encendida sin haber confirmado nunca el aviso.
     *
     * Decide qué libros se envían: los que se leen desde aquí, con los trozos que ya tuvieran leídos
     * (`EnqueueBookSummaries.enqueueTouchedSince`), y no los leídos antes y no tocados después. Sin él,
     * encender la función mandaría al PC de golpe todo lo leído en meses. [coherent] lo borra al apagar:
     * volver a encender es empezar a contar otra vez.
     */
    val remoteLlmAcceptedAt: Instant? = null,
    val ondeviceLlmEnabled: Boolean = false,
    val gazeTrackingEnabled: Boolean = false,
    /** 1 de cada N ítems se guarda en `presentation_sample` (docs/03 §2.4). */
    val timingSampleRate: Int = 20,
    /** Activada por defecto y desactivable (docs/10 §79b): distingue saber de acertar. */
    val confidenceRatingEnabled: Boolean = true,
    // --- lector cómodo y carpeta vigilada (fase 11) ---
    /**
     * Cómo se ve el lector cómodo (G589). Va en su propio tipo porque no son los ajustes del RSVP: el
     * mismo nombre en los dos sitios —el tema, la letra, el tamaño— significa cosas distintas.
     */
    val comfort: ComfortPreferences = ComfortPreferences(),
    /**
     * La carpeta que la biblioteca revisa al abrirse (G615): el URI del árbol elegido con
     * `ACTION_OPEN_DOCUMENT_TREE`, tal cual lo dio el sistema. `""` = ninguna, el valor de fábrica.
     *
     * Que el URI esté aquí no dice que se pueda leer: el permiso persistente lo concede el sistema, no
     * viaja en la copia de seguridad y puede retirarse, así que quien revisa la carpeta lo comprueba
     * cada vez. No va a [SessionConfigSnapshot]: no cambia cómo se presenta nada.
     */
    val watchedFolderUri: String = "",
    /**
     * Los `documentId` de los hijos de la carpeta vigilada que ya se **importaron o se descartaron**
     * (G615). Un hijo nuevo es uno que no está aquí; importarlo o descartarlo lo añade, así que lo
     * descartado no se vuelve a ofrecer. Vacío de fábrica.
     */
    val watchedFolderSeen: Set<String> = emptySet(),
)

/** Las fuentes del lector (docs/07 §1.2, docs/10 §109a y §110b). El id se guarda en la sesión. */
object FontFamilyId {
    const val ATKINSON_HYPERLEGIBLE_NEXT = "ATKINSON_HYPERLEGIBLE_NEXT"

    /** Monoespaciada, como condición experimental: ¿mejora el ORP si la métrica es exacta? */
    const val ATKINSON_HYPERLEGIBLE_MONO = "ATKINSON_HYPERLEGIBLE_MONO"

    /** La del sistema: la de las sesiones anteriores al 19-09-2026, y una opción más en Ajustes. */
    const val SYSTEM = "SYSTEM"

    /**
     * Literata (OFL 1.1), redonda y cursiva, empaquetada para el lector cómodo (fase 11, G590). **Solo
     * la ofrece el lector cómodo** ([ComfortLimits.FONTS]) y está fuera de la lista del RSVP a
     * propósito: una letra más en el RSVP sería otra condición de presentación que comparar, y la fase
     * no la pide. Una sesión del RSVP que la trajera congelada se pinta con la del sistema, como
     * cualquier identificador que el RSVP no conoce.
     */
    const val LITERATA = "LITERATA"
}

/**
 * Los ajustes del **lector cómodo** (fase 11, G589): cómo se ve un libro propio leído en páginas, a
 * gusto y fuera de la medida ([ReadingMode.COMFORT]). Son independientes de los del RSVP —la letra, el
 * tamaño y el tema de [UserPreferences] siguen siendo los de entrenar— y no tienen sección en Ajustes:
 * se cambian en el panel «Aa» del propio lector.
 *
 * Todo lo que pinta la página se congela en la sesión cómoda con [asComfort] (CLAUDE.md, regla 6): el
 * tema, la letra, el tamaño, el interlineado, los márgenes ya resueltos, el justificado, los guiones, si se
 * pasa página o se desplaza el texto y la animación del paso de página. **Las teclas de volumen no**: no
 * cambian lo que se ve, solo cómo se pasa la página, y el lector cómodo no tiene ritmo que medir (G586).
 *
 * [coherent] acota el tamaño al intervalo de [ComfortLimits], lleva el interlineado al ofrecido más
 * cercano y devuelve una letra que el lector cómodo no ofrece a [FontFamilyId.LITERATA].
 */
data class ComfortPreferences(
    /** Sepia de fábrica (G589); los cuatro posibles son los de [ReaderTheme]. */
    val theme: ReaderTheme = ReaderTheme.SEPIA,
    /** Uno de [ComfortLimits.FONTS], por su identificador de [FontFamilyId]. */
    val font: String = FontFamilyId.LITERATA,
    /** De [ComfortLimits.MIN_FONT_SP] a [ComfortLimits.MAX_FONT_SP], en pasos de [ComfortLimits.FONT_STEP_SP]. */
    val fontSizeSp: Float = 19f,
    /** El interlineado, en em: uno de [ComfortLimits.LINE_HEIGHTS]. */
    val lineHeightEm: Float = 1.6f,
    /** Los márgenes laterales; en tableta el renglón lo limita además el tope de caracteres (G618). */
    val margins: ComfortMargins = ComfortMargins.MEDIUM,
    /** Texto justificado. */
    val justified: Boolean = true,
    /** Partición de palabras con guion al final del renglón, con el idioma del texto (G604). */
    val hyphenated: Boolean = true,
    /**
     * Cómo se avanza por el texto: pasando página, que es lo de fábrica y lo que hacía el lector cómodo
     * hasta la v13, o en desplazamiento continuo. Se congela en la sesión (`continuousScroll`).
     */
    val pageTurn: PageTurnMode = PageTurnMode.PAGES,
    /**
     * Si el paso de página se anima; sin animación, la página cambia de golpe. Solo dice algo cuando se
     * pasa página: en desplazamiento continuo no hay paso que animar, y lo que se congela entonces es false
     * ([animatesPageTurns]).
     */
    val pageAnimation: Boolean = true,
    /** Si las teclas de volumen pasan página. No va a la sesión: no cambia lo que se ve. */
    val volumeKeys: Boolean = false,
) {
    /**
     * Si de verdad se anima algún paso de página: con [pageAnimation] encendido **y** pasando página. Es lo que
     * congela [asComfort] en `pageTurnAnimated`, porque lo congelado es lo pintado: en desplazamiento continuo
     * no se pasa ninguna página, y decir que se animó sería afirmar lo que no ocurrió.
     */
    val animatesPageTurns: Boolean
        get() = pageAnimation && pageTurn == PageTurnMode.PAGES
}

/**
 * Cómo avanza el lector cómodo por el texto (v13). Se guarda en el Proto con una correspondencia **explícita**
 * de cada valor, nunca por su ordinal (G433), como [ComfortMargins], y en la sesión como un booleano
 * (`SessionConfigSnapshot.continuousScroll`): el RSVP y la página de los modos 1 y 5 no son ninguno de los
 * dos, y un booleano sí puede decir de ellos lo que hacen, que es no desplazar el texto.
 */
enum class PageTurnMode {
    /** Una página entera cada vez, con el gesto o las zonas de toque: lo de fábrica. */
    PAGES,

    /** El texto corre hacia arriba y hacia abajo bajo el dedo, sin páginas, como una web. */
    SCROLL,
}

/**
 * Los tres márgenes laterales del lector cómodo, con su anchura en dp. El valor que se congela en la
 * sesión no es este enum sino el margen **ya resuelto** por el lector (`asComfort(comfort, marginDp)`),
 * porque en una pantalla ancha lo fija el tope de renglón y no el ajuste.
 *
 * Se guarda en el Proto con una correspondencia **explícita** de cada valor, nunca por su ordinal
 * (G433): reordenar o intercalar uno no puede cambiar lo que dice un ajuste ya guardado.
 */
enum class ComfortMargins(val dp: Int) {
    NARROW(NARROW_MARGIN_DP),
    MEDIUM(MEDIUM_MARGIN_DP),
    WIDE(WIDE_MARGIN_DP),
}

private const val NARROW_MARGIN_DP = 16
private const val MEDIUM_MARGIN_DP = 26
private const val WIDE_MARGIN_DP = 40

/**
 * Lo que el lector cómodo ofrece y [coherent] impone (fase 11, G589 y G590). Son públicos para que el
 * panel «Aa» construya sus controles con los mismos números que luego se aplican.
 */
object ComfortLimits {
    const val MIN_FONT_SP: Float = 14f
    const val MAX_FONT_SP: Float = 32f

    /** El paso del tamaño: un sp. Un tamaño entre dos pasos se lleva al más cercano. */
    const val FONT_STEP_SP: Float = 1f

    /** Los tres interlineados que se ofrecen, en em, de más apretado a más suelto. */
    val LINE_HEIGHTS: List<Float> = listOf(1.4f, 1.6f, 1.8f)

    /**
     * Las tres letras que se ofrecen. Atkinson Hyperlegible Next no tiene cursiva empaquetada: con ella
     * la cursiva de un libro sale **sintética** (inclinada por el sistema), y el panel lo dice.
     */
    val FONTS: List<String> = listOf(
        FontFamilyId.LITERATA,
        FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT,
        FontFamilyId.SYSTEM,
    )
}

/** Los valores de partida del modelo del PC (fase 9, docs/10 §146d). */
object RemoteModelDefaults {
    /**
     * El modelo de partida, elegido con una prueba real sobre tres textos del corpus (30-09-2026): unos
     * 10 s por trozo y las seis claves bien marcadas. Es el nombre que tiene en Ollama.
     */
    const val MODEL = "qwen3.5:9b"
}

/**
 * Los límites de la agrupación por fijaciones que impone [coherent] (docs/04 §4, fase 4). Son
 * públicos para que Ajustes, el panel del lector y los atajos de teclado construyan sus controles
 * con los mismos números que luego se aplican, y `:engine:chunking` los usa como sus propios topes:
 * una sola fuente para el mismo número.
 */
object ChunkingDefaults {
    /** Reparte el tiempo con `msGrupo = a + b·caracteres`: la recomendada de docs/10 §48b. */
    const val TIMING_FIXED_PLUS_LINEAR = "FIXED_PLUS_LINEAR"

    /** Suma las duraciones individuales: más lenta y más conservadora (docs/04 §4.3). */
    const val TIMING_PROPORTIONAL = "PROPORTIONAL"

    /** Las dos variantes que existen. Un identificador que no esté aquí lo corrige [coherent]. */
    val TIMING_IDS = setOf(TIMING_FIXED_PLUS_LINEAR, TIMING_PROPORTIONAL)

    /**
     * La versión del coste con que se eligieron los grupos (docs/04 §4.2). Es un identificador de
     * fórmula, como `difficultyFormulaId`: los pesos no se ajustan desde la interfaz, así que lo
     * que hay que poder responder dos años después es con qué versión se agrupó, no con qué pesos.
     */
    const val STRATEGY_DP_V1 = "DP_V1"

    val STRATEGY_IDS = setOf(STRATEGY_DP_V1)

    /**
     * El centinela de antes de la fase 4, cuando la agrupación no existía: el .proto de docs/03 §3
     * lo dice con todas las letras, «NONE hasta la fase 4». En las sesiones ya guardadas sigue
     * significando eso y no se toca; como **ajuste vigente** ya no es un valor válido, y [coherent]
     * lo sustituye por el que corresponde.
     */
    const val LEGACY_NONE = "NONE"
}

object FixationLimits {
    /**
     * Palabras por fijación como mucho (docs/10 §52b). Pasar de ahí contradice lo que sabemos de la
     * amplitud perceptiva (docs/01 §1), que es asimétrica y modesta: unos 3–4 caracteres a la
     * izquierda de la fijación y 14–15 a la derecha.
     *
     * De aquí sale también qué hacen las teclas `7`, `8` y `9` de docs/07 §2.6, que piden más de lo
     * que hay: se acotan a este tope, no se ignoran, porque ignorarlas dejaría la tecla muerta sin
     * decir por qué.
     */
    const val MAX_WORDS_PER_FIXATION = 6

    /** Una palabra por presentación: el modo 2, sin agrupar. */
    const val MIN_WORDS_PER_FIXATION = 1

    /** Tres fijaciones por renglón, donde empieza la progresión de docs/04 §4.4. */
    const val MAX_FIXATIONS_PER_LINE = 3

    /**
     * Una fijación por renglón. docs/10 §53b la deja solo «si la comprensión aguanta»: la
     * progresión normal es 3 → 2, y bajar a 1 lo propone el adaptativo, que es de la fase 5.
     */
    const val MIN_FIXATIONS_PER_LINE = 1
}

/**
 * Cuánta ayuda visual se da sobre la zona activa (docs/04 §4.4). Se guarda como entero en
 * `SessionConfigSnapshot.guideLevel` y en los ajustes, así que aquí solo se interpreta: añadir un
 * nivel cambiaría el significado de lo ya escrito.
 *
 * La progresión va **hacia abajo**. La propone el adaptativo cuando la comprensión se mantiene tres
 * sesiones en el nivel actual (docs/04 §4.4), y responde a no hacer que el lector dependa
 * permanentemente de una guía: el destino del entrenamiento es leer sin ella.
 */
enum class GuideLevel {
    /** 0 — Nada. Solo el ritmo temporal. */
    NONE,

    /** 1 — Solo un punto de fijación tenue, sin resalte de zona. */
    POINT,

    /** 2 — Zona activa resaltada, resto del texto legible. */
    ZONE,

    /** 3 — Zona activa con fondo, punto de fijación marcado y resto del texto atenuado. */
    ZONE_AND_DIM,
    ;

    /**
     * El entero que se guarda. **El orden de las constantes es el dato**, de menos ayuda a más:
     * reordenarlas cambiaría el significado de cada sesión ya escrita. `GuideLevelTest` lo fija.
     */
    val level: Int get() = ordinal

    /**
     * Si se dibuja el punto donde mirar: marcado en el 3 y tenue en el 1, y **no en el 2**, que la
     * tabla de docs/04 §4.4 describe como «zona activa resaltada, resto legible» y nada más.
     */
    val showsFixationPoint: Boolean get() = this == ZONE_AND_DIM || this == POINT

    /** Si la zona activa lleva resalte. */
    val highlightsZone: Boolean get() = this == ZONE || this == ZONE_AND_DIM

    /** Si el resto del texto se atenúa. */
    val dimsRest: Boolean get() = this == ZONE_AND_DIM

    companion object {
        /** El nivel de partida del nivel 1 de docs/07 §6: toda la ayuda. */
        val DEFAULT: GuideLevel = ZONE_AND_DIM

        val MIN_LEVEL: Int = NONE.level
        val MAX_LEVEL: Int = ZONE_AND_DIM.level

        /** El nivel de [level], acotado al rango: un entero fuera de rango no inventa un nivel nuevo. */
        fun of(level: Int): GuideLevel {
            val clamped = level.coerceIn(MIN_LEVEL, MAX_LEVEL)
            return entries.first { it.level == clamped }
        }
    }
}

/**
 * Los límites del tamaño de trozo que impone [coherent] (docs/10 §68d). Son públicos para que
 * Ajustes construya sus controles con los mismos números que luego se aplican.
 */
object ChunkSizeLimits {
    /**
     * Suelo del mínimo: 100 palabras son 15 s a 400 WPM, y por debajo un trozo no da para las
     * preguntas de comprensión ni para una velocidad medida con algo de precisión.
     */
    const val MIN_WORDS_FLOOR = 100

    /** Techo del mínimo. */
    const val MIN_WORDS_CEILING = 2_000

    /**
     * Separación mínima entre el mínimo y el máximo. Los trozos terminan en fin de párrafo (§69b):
     * con un intervalo más estrecho casi ningún corte cae dentro y casi todos se forzarían por frase.
     */
    const val MIN_SPAN = 100

    /**
     * Techo del máximo, el doble del techo del mínimo: 4.000 palabras son 16 minutos a 250 WPM, más
     * de media sesión de 27 minutos. Más largo ya no es un trozo comparable con otro (docs/05 §5).
     */
    const val MAX_WORDS_CEILING = 4_000
}

/**
 * Los límites de la distancia ojo-pantalla que impone [coherent] (docs/10 §115, docs/04 §8). Son
 * públicos para que Ajustes construya su control con los mismos números que luego se aplican.
 */
object EyeDistanceLimits {
    /** Sin introducir: el campo visual no puede pasar de grados a milímetros y lo pide antes de empezar. */
    const val NOT_ENTERED = 0

    /** 20 cm: más cerca, la pantalla de un móvil ya no se enfoca con comodidad. */
    const val MIN_CM = 20

    /** 80 cm: más lejos, el brazo no llega a sostener el móvil. */
    const val MAX_CM = 80
}

/**
 * Los límites de la hora del aviso de retención (docs/10 §94b), públicos para que Ajustes construya su
 * control con los mismos números que impone [coherent]. No hay centinela de «sin aviso»: eso es `null`
 * en [UserPreferences.deferredRetentionNotificationHour], porque 0 es una hora válida —medianoche— y un
 * centinela dentro del rango de horas no se podría distinguir de una hora elegida.
 */
object DeferredRetentionLimits {
    /** Medianoche: la primera hora del día, y el borde por debajo del cual la fila queda «sin aviso». */
    const val MIN_HOUR = 0

    /** Las once de la noche: la última hora que existe en un reloj de 24 horas. */
    const val MAX_HOUR = 23

    /** Las horas que [coherent] admite; cualquier otra deja el aviso en `null`. */
    val HOURS = MIN_HOUR..MAX_HOUR
}

/**
 * Enciende o apaga las sondas diferidas **dejando constancia de quién lo hizo** (docs/10 §96d). Es el
 * camino por el que pasa el interruptor de Ajustes, porque el ajuste no viaja solo:
 *
 * - Encenderlas borra la marca del apagado automático —ya no es cierto que las tenga apagadas la app— y
 *   estampa [UserPreferences.deferredRetentionSkipsCountedFrom] en [at]: el recuento de omisiones
 *   empieza de cero, que es lo que hace **reversible** el apagado de §96d. Sin eso, la racha derivada
 *   seguiría valiendo tres y se apagarían otra vez en la siguiente sonda.
 * - Apagarlas a mano borra la marca también: desde ese momento están apagadas porque lo dijo el lector, y
 *   Ajustes no puede contar otra cosa. No mueve el «cuenta desde», que solo lo mueve encenderlas.
 *
 * [at] es el instante en que se tocó el interruptor y lo da el reloj de quien llama: `:core:model` es
 * Kotlin puro y aquí no se consulta ningún reloj.
 */
fun UserPreferences.withDeferredRetentionProbes(
    enabled: Boolean,
    at: Instant,
): UserPreferences = copy(
    deferredRetentionEnabled = enabled,
    deferredRetentionAutoDisabledAt = null,
    deferredRetentionSkipsCountedFrom = if (enabled) at else deferredRetentionSkipsCountedFrom,
)

/**
 * El apagado automático de docs/10 §96d: tres omisiones seguidas y las sondas diferidas se apagan solas,
 * dejando la fecha para que Ajustes lo cuente. Lo llama quien cuenta las omisiones, no Ajustes: el
 * interruptor de la pantalla es siempre [withDeferredRetentionProbes], que es lo que distingue el
 * apagado del lector del de la app.
 *
 * No toca el «cuenta desde»: las omisiones que llevaron a este apagado siguen siendo las que eran, y lo
 * que las perdona es que el lector vuelva a encender las sondas.
 */
fun UserPreferences.withDeferredRetentionProbesDisabledByApp(at: Instant): UserPreferences = copy(
    deferredRetentionEnabled = false,
    deferredRetentionAutoDisabledAt = at,
)

/**
 * Confirma el aviso de docs/10 §147b —«Enviar a host:puerto»—: enciende el modelo del PC con esa
 * dirección y ese servidor aceptado y, si la función estaba apagada, estampa
 * [UserPreferences.remoteLlmAcceptedAt] en [at]. Es el camino por el que pasa la confirmación de Ajustes,
 * como [withDeferredRetentionProbes] lo es del interruptor de las sondas: el instante no viaja solo, y así
 * la regla vive en un sitio, con su test, y no en cada pantalla que confirme.
 *
 * Con la función ya encendida —cambiar de dirección vuelve a pedir el aviso— el instante no se mueve: lo
 * leído desde entonces se leyó con la función encendida, y moverlo dejaría fuera de la cola los textos
 * leídos entre medias que todavía no se hubieran encolado. Encendida y **sin** instante —sin haber
 * confirmado nunca—, esta es la primera confirmación y se estampa.
 *
 * [acceptedHost] es el [RemoteEndpoint.authority] que nombró el aviso, y [at], el instante de la
 * confirmación según el reloj de quien llama: `:core:model` es Kotlin puro y aquí no se consulta ningún
 * reloj. El resultado pasa por [coherent], como cualquier ajuste.
 */
fun UserPreferences.withRemoteModelConfirmed(
    serverUrl: String,
    acceptedHost: String,
    at: Instant,
): UserPreferences = copy(
    remoteLlmEnabled = true,
    remoteLlmServerUrl = serverUrl,
    remoteLlmAcceptedHost = acceptedHost,
    remoteLlmAcceptedAt = remoteLlmAcceptedAt.takeIf { remoteLlmEnabled } ?: at,
)

/**
 * Los ajustes con sus invariantes: `minWpm < maxWpm`, el WPM inicial entre los dos, paso y suelo
 * positivos, y el tope de velocidad por debajo de la que haría que el suelo de palabra igualara o
 * superara la duración base, porque ahí la renormalización de docs/04 §2.2 no tiene solución
 * (`minWordMillis < 60 000 / wpm`). Ajustes y lector pasan por aquí: lo que se guarda y lo que se
 * lee son siempre coherentes, también si un ajuste antiguo dejó de serlo al cambiar otro.
 *
 * La agrupación (fase 4): palabras por fijación y fijaciones por renglón dentro de
 * [FixationLimits], y el nivel de guía dentro de [GuideLevel]. Aquí es donde se acotan las teclas
 * `1`–`9` de docs/07 §2.6, que pueden pedir más palabras por fijación de las que hay.
 *
 * Y los dos identificadores de [ChunkingDefaults], que se corrigen a un valor conocido si traen
 * otro: el centinela `NONE` de antes de la fase 4, o cualquier cosa que dejara una versión futura.
 * No es celo: una fila de Ajustes que no encuentra su valor enseña el primero de la lista, y
 * entonces la pantalla dice una cosa y la sesión guarda otra.
 *
 * El tamaño de trozo (fase 2, docs/10 §68d): el mínimo entre [ChunkSizeLimits.MIN_WORDS_FLOOR] y
 * [ChunkSizeLimits.MIN_WORDS_CEILING], y el máximo al menos [ChunkSizeLimits.MIN_SPAN] por encima
 * del mínimo y como mucho [ChunkSizeLimits.MAX_WORDS_CEILING]. Manda el mínimo: si el máximo no
 * cabe por encima, es el máximo el que sube.
 *
 * La fase 6: la distancia ojo-pantalla se queda en [EyeDistanceLimits.NOT_ENTERED] o entre
 * [EyeDistanceLimits.MIN_CM] y [EyeDistanceLimits.MAX_CM] —una negativa no se ha introducido, y una
 * fuera del intervalo se acota a él—, y la sesión por defecto es la completa o la corta: cualquier
 * otra clase, que «Entrenar» no sabe ofrecer, vuelve a la completa.
 *
 * La fase 7, la retención diferida, con dos invariantes que no son recortes de rango sino de
 * honestidad. Una hora de aviso fuera de [DeferredRetentionLimits.HOURS] queda **sin aviso**, que es su
 * valor por defecto: acotarla a 0 o a 23 avisaría a una hora que nadie eligió. Y la marca del apagado
 * automático se borra si las sondas están encendidas: con las dos cosas a la vez, Ajustes diría que las
 * apagó la app mientras están funcionando, que es exactamente la clase de frase que vigila P1.
 *
 * La fase 9, el modelo del PC. La dirección se guarda como [RemoteEndpoint.baseUrl] si se entiende, y
 * recortada y sin inventar nada si no: completarla a medias guardaría una dirección que nadie escribió.
 * Un modelo en blanco vuelve a [RemoteModelDefaults.MODEL]. Y con la función apagada no queda ni servidor
 * aceptado ni instante: docs/10 §147b pide confirmar **al activar**, y un consentimiento que sobreviviera
 * al apagado se reutilizaría sin aviso al volver a encender. El servidor aceptado se guarda en minúsculas,
 * que es como lo escribe [RemoteEndpoint.authority], porque se compara con él letra a letra.
 *
 * La fase 11, el lector cómodo ([ComfortPreferences]): el tamaño de letra dentro de [ComfortLimits] y en
 * su paso, el interlineado al ofrecido más cercano y una letra que el lector cómodo no ofrece —una que
 * dejara una versión futura, o la mono del RSVP— a [FontFamilyId.LITERATA]. Como con los identificadores
 * de la agrupación, no es celo: el panel «Aa» enseñaría una opción y la sesión congelaría otra. Un tamaño
 * o un interlineado que no es un número vuelve al de fábrica, porque no hay un «más cercano» a NaN. La
 * carpeta vigilada pasa tal cual: un URI no se arregla, se comprueba al usarlo.
 */
fun UserPreferences.coherent(): UserPreferences {
    val floor = minWordMillis.coerceAtLeast(1)
    val max = minOf(maxWpm, (MILLIS_PER_MINUTE - 1) / floor).coerceAtLeast(2)
    val min = minWpm.coerceIn(1, max - 1)
    val chunkMin = chunkMinWords.coerceIn(ChunkSizeLimits.MIN_WORDS_FLOOR, ChunkSizeLimits.MIN_WORDS_CEILING)
    return copy(
        minWpm = min,
        maxWpm = max,
        defaultWpm = defaultWpm.coerceIn(min, max),
        wpmStep = wpmStep.coerceAtLeast(1),
        minWordMillis = floor,
        chunkMinWords = chunkMin,
        chunkMaxWords = chunkMaxWords.coerceIn(chunkMin + ChunkSizeLimits.MIN_SPAN, ChunkSizeLimits.MAX_WORDS_CEILING),
        wordsPerFixation = wordsPerFixation.coerceIn(
            FixationLimits.MIN_WORDS_PER_FIXATION,
            FixationLimits.MAX_WORDS_PER_FIXATION,
        ),
        fixationsPerLine = fixationsPerLine.coerceIn(
            FixationLimits.MIN_FIXATIONS_PER_LINE,
            FixationLimits.MAX_FIXATIONS_PER_LINE,
        ),
        guideLevel = guideLevel.coerceIn(GuideLevel.MIN_LEVEL, GuideLevel.MAX_LEVEL),
        chunkTimingId = chunkTimingId.takeIf { it in ChunkingDefaults.TIMING_IDS }
            ?: ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR,
        chunkingStrategyId = chunkingStrategyId.takeIf { it in ChunkingDefaults.STRATEGY_IDS }
            ?: ChunkingDefaults.STRATEGY_DP_V1,
        eyeDistanceCm = if (eyeDistanceCm <= EyeDistanceLimits.NOT_ENTERED) {
            EyeDistanceLimits.NOT_ENTERED
        } else {
            eyeDistanceCm.coerceIn(EyeDistanceLimits.MIN_CM, EyeDistanceLimits.MAX_CM)
        },
        defaultSessionKind = defaultSessionKind.takeIf { it == SessionPlanKind.FULL || it == SessionPlanKind.SHORT }
            ?: SessionPlanKind.FULL,
        deferredRetentionNotificationHour = deferredRetentionNotificationHour
            ?.takeIf { it in DeferredRetentionLimits.HOURS },
        deferredRetentionAutoDisabledAt = deferredRetentionAutoDisabledAt.takeIf { !deferredRetentionEnabled },
        remoteLlmServerUrl = RemoteEndpoint.parse(remoteLlmServerUrl)?.baseUrl ?: remoteLlmServerUrl.trim(),
        remoteLlmModel = remoteLlmModel.trim().ifBlank { RemoteModelDefaults.MODEL },
        remoteLlmAcceptedHost = if (remoteLlmEnabled) remoteLlmAcceptedHost.trim().lowercase() else "",
        remoteLlmAcceptedAt = remoteLlmAcceptedAt.takeIf { remoteLlmEnabled },
        comfort = comfort.coherent(),
    )
}

/** La parte de [coherent] del lector cómodo; el tema, los márgenes y los interruptores no tienen nada que acotar. */
private fun ComfortPreferences.coherent(): ComfortPreferences {
    val defaults = ComfortPreferences()
    val size = if (fontSizeSp.isNaN()) {
        defaults.fontSizeSp
    } else {
        val clamped = fontSizeSp.coerceIn(ComfortLimits.MIN_FONT_SP, ComfortLimits.MAX_FONT_SP)
        val steps = ((clamped - ComfortLimits.MIN_FONT_SP) / ComfortLimits.FONT_STEP_SP).roundToInt()
        (ComfortLimits.MIN_FONT_SP + steps * ComfortLimits.FONT_STEP_SP).coerceAtMost(ComfortLimits.MAX_FONT_SP)
    }
    return copy(
        font = font.takeIf { it in ComfortLimits.FONTS } ?: FontFamilyId.LITERATA,
        fontSizeSp = size,
        lineHeightEm = if (lineHeightEm.isNaN()) {
            defaults.lineHeightEm
        } else {
            // acotado antes, para que un infinito vaya al extremo que le toca y no empate con todos
            val clamped = lineHeightEm.coerceIn(ComfortLimits.LINE_HEIGHTS.min(), ComfortLimits.LINE_HEIGHTS.max())
            ComfortLimits.LINE_HEIGHTS.minBy { abs(it - clamped) }
        },
    )
}

private const val MILLIS_PER_MINUTE = 60_000
