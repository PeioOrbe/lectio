package app.lectio.domain

import app.lectio.core.model.TextGenre
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.tokenizer.Token

/**
 * Los umbrales de [GenreHeuristic]. Ninguno sale de un estudio: son una conjetura (docs/01 🟦) para
 * que la propuesta acierte en los casos claros, y el usuario confirma o corrige cada una (docs/10
 * §71b). Si se recalibran, se hace aquí y con los textos que el usuario haya etiquetado a mano.
 *
 * Las tasas van **por cada 1.000 palabras** ([Token.isWord]), y cada regla pide además un mínimo de
 * apariciones: en un texto de 40 palabras, una sola «ley» ya sería un 25 por mil.
 */
data class GenreHeuristicConfig(
    /**
     * Registro jurídico: 15 por mil, una palabra de la lista cada ~65. En prosa corriente «ley» o
     * «tribunal» salen de vez en cuando; en un texto legal, «artículo», «disposición» o «apartado»
     * salen en casi cada párrafo.
     */
    val legalPerThousand: Double = 15.0,
    val legalMinCount: Int = 5,
    /**
     * Citas entre paréntesis con año, «(García, 2004)» o «(2004: 17)», y «et al.»: 2 por mil ya es
     * un texto que cita, cosa que casi no hace la divulgación.
     */
    val citationsPerThousand: Double = 2.0,
    /**
     * Años sueltos y cifras con unidad juntos, cuando no hay citas: 10 por mil, un dato cada 100
     * palabras. Por debajo cabe un libro de historia divulgativa, que también da años.
     */
    val datesAndUnitsPerThousand: Double = 10.0,
    val academicMinCount: Int = 3,
    /** Cifras con unidad («25 %», «3,5 mg», «40 °C»): desde 2 por mil el texto académico es CIENTIFICO. */
    val unitsPerThousandForScience: Double = 2.0,
    /** Diálogo: al menos esta proporción de párrafos empieza con raya. */
    val dialogueParagraphRatio: Double = 0.10,
    /** «Frases cortas» de la narrativa: como mucho estas palabras por frase de media. */
    val narrativeMaxSentenceWords: Double = 18.0,
    /**
     * INFLESZ desde el que una narración es sencilla: 65, el principio de «bastante fácil» en la
     * escala de Barrio (docs/04 §5.1).
     */
    val easyNarrativeInflesz: Double = 65.0,
    /**
     * INFLESZ desde el que un texto expositivo es divulgación y no ensayo: 55, el principio de
     * «normal» en la misma escala. Por debajo, «algo difícil», que es donde cae el ensayo.
     */
    val easyExpositoryInflesz: Double = 55.0,
)

/**
 * La propuesta de género al importar (docs/05 §6, docs/10 §71b: automática con confirmación del
 * usuario): "a partir de los indicadores de dificultad y del vocabulario". Es una hipótesis de la
 * app (docs/01 🟦) y solo propone; el usuario confirma o cambia, y se guarda quién lo puso.
 *
 * Reglas, en este orden, sobre el cuerpo y sus tokens (umbrales en [GenreHeuristicConfig]):
 *
 * 1. **JURIDICO**: palabras del registro jurídico ([LEGAL_WORDS]: artículo, ley, decreto,
 *    disposición, resolución, tribunal…) por encima de su tasa. Va primero porque un texto legal
 *    también cita artículos con cifras, y la regla 2 lo tomaría por académico.
 * 2. **CIENTIFICO** o **ACADEMICO**: citas entre paréntesis con año, o años y cifras con unidad
 *    muy densos. Entre los dos decide la medida: con cifras con unidad es CIENTIFICO (experimentos,
 *    datos) y sin ellas ACADEMICO (humanidades y ciencias sociales, que citan pero no miden).
 * 3. **NARRATIVA_SENCILLA** o **LITERATURA**: diálogo con raya y frases cortas. Sencilla si el
 *    INFLESZ es alto; si no, literatura.
 * 4. Por defecto, **DIVULGACION** si el texto es fácil (INFLESZ de «normal» para arriba) y
 *    **ENSAYO** si no. Sin palabras no hay indicio de nada: DIVULGACION, el género del texto de
 *    calibración.
 *
 * No propone nunca TECNICO, FILOSOFIA ni NOTICIAS: con estos indicadores no se distinguen de
 * ENSAYO o DIVULGACION sin acertar menos de lo que fallan. Los pone el usuario.
 *
 * Es lineal en el texto: un recorrido por los tokens y dos expresiones regulares sobre el cuerpo.
 */
object GenreHeuristic {
    fun suggest(
        body: String,
        tokens: List<Token>,
        metrics: TextMetrics,
        config: GenreHeuristicConfig = GenreHeuristicConfig(),
    ): TextGenre {
        val words = metrics.wordCount
        if (words == 0) return TextGenre.DIVULGACION
        val signals = Signals.of(body, tokens)
        fun perThousand(count: Int) = count * PER_THOUSAND / words
        val citations = signals.citations
        val datesAndUnits = signals.years + signals.units
        val inflesz = metrics.inflesz ?: 0.0
        return when {
            signals.legal >= config.legalMinCount && perThousand(signals.legal) >= config.legalPerThousand ->
                TextGenre.JURIDICO
            isAcademic(citations, datesAndUnits, ::perThousand, config) ->
                if (perThousand(signals.units) >= config.unitsPerThousandForScience) {
                    TextGenre.CIENTIFICO
                } else {
                    TextGenre.ACADEMICO
                }
            signals.dialogueRatio >= config.dialogueParagraphRatio &&
                metrics.meanSentenceLength <= config.narrativeMaxSentenceWords ->
                if (inflesz >= config.easyNarrativeInflesz) TextGenre.NARRATIVA_SENCILLA else TextGenre.LITERATURA
            inflesz >= config.easyExpositoryInflesz -> TextGenre.DIVULGACION
            else -> TextGenre.ENSAYO
        }
    }

    private fun isAcademic(
        citations: Int,
        datesAndUnits: Int,
        perThousand: (Int) -> Double,
        config: GenreHeuristicConfig,
    ): Boolean = (citations >= config.academicMinCount && perThousand(citations) >= config.citationsPerThousand) ||
        (datesAndUnits >= config.academicMinCount && perThousand(datesAndUnits) >= config.datesAndUnitsPerThousand)

    /**
     * Palabras del registro jurídico, en minúsculas, con sus plurales. Son las del articulado y
     * los tribunales, no las que un periódico usa de paso («gobierno», «juez») ni las que en prosa
     * corriente significan otra cosa («recurso», «fallo», «párrafo», «procedimiento»).
     */
    val LEGAL_WORDS: Set<String> = setOf(
        "artículo", "artículos", "art", "arts", "ley", "leyes", "decreto", "decretos", "disposición",
        "disposiciones", "resolución", "resoluciones", "tribunal", "tribunales", "sentencia", "sentencias",
        "jurisprudencia", "reglamento", "reglamentos", "apartado", "apartados", "precepto", "preceptos",
        "normativa", "recurrente", "demandante", "demandado", "juzgado", "juzgados", "derogación",
        "derogado", "derogada", "estatuto", "ordenamiento",
    )

    private const val PER_THOUSAND = 1_000.0

    /** Lo que las reglas cuentan, en un solo recorrido. */
    private class Signals(
        val legal: Int,
        val years: Int,
        val units: Int,
        val citations: Int,
        val dialogueRatio: Double,
    ) {
        companion object {
            fun of(
                body: String,
                tokens: List<Token>,
            ): Signals {
                var legal = 0
                var years = 0
                var paragraphs = 0
                var dialogue = 0
                var paragraphStart = true
                for (t in tokens) {
                    if (t.kind == Token.Kind.PARAGRAPH_BREAK) continue
                    if (paragraphStart) {
                        paragraphs++
                        if (t.leadingPunct.startsWith(DIALOGUE_DASH)) dialogue++
                    }
                    paragraphStart = t.isParagraphEnd
                    when (t.kind) {
                        Token.Kind.WORD -> if (body.substring(t.start, t.end).lowercase() in LEGAL_WORDS) legal++
                        Token.Kind.NUMBER -> if (YEAR.matches(body.subSequence(t.start, t.end))) years++
                        else -> Unit
                    }
                }
                val citations = CITATION.findAll(body).count { YEAR_INSIDE.containsMatchIn(it.value) } +
                    ET_AL.findAll(body).count()
                return Signals(
                    legal = legal,
                    years = years,
                    units = NUMBER_WITH_UNIT.findAll(body).count(),
                    citations = citations,
                    dialogueRatio = if (paragraphs == 0) 0.0 else dialogue.toDouble() / paragraphs,
                )
            }
        }
    }

    /** La raya de diálogo (docs/04 §1): el tokenizador la deja en los signos de apertura. */
    private const val DIALOGUE_DASH = "—"

    /** Un año de 1500 a 2099, que es lo que citan los textos que la app puede recibir. */
    private val YEAR = Regex("1[5-9]\\d{2}|20\\d{2}")

    /** Un paréntesis corto en una sola línea: donde van las citas. */
    private val CITATION = Regex("\\([^()\\n]{1,120}\\)")

    /** El año de una cita: «2004», «2004a», «2004: 17». */
    private val YEAR_INSIDE = Regex("(?<!\\d)(1[5-9]\\d{2}|20\\d{2})[a-z]?(?!\\d)")

    private val ET_AL = Regex("\\bet al\\.")

    /**
     * Una cifra seguida de una unidad, con espacio (también fino) o sin él: «25 %», «3,5 mg»,
     * «40 °C». Solo unidades que en prosa no son otra cosa: «a», «e» o «y» no están.
     */
    private val NUMBER_WITH_UNIT = Regex(
        "(?<![\\p{L}\\d])\\d+(?:[.,]\\d+)?[ \\u2009\\u202F]?" +
            "(?:%|‰|°C|ºC|°|mg|kg|µg|μg|g|km|cm|mm|nm|µm|μm|m|ml|mL|l|L|ms|s|min|h|Hz|kHz|MHz|GHz|" +
            "mmol|mol|kcal|kJ|J|kW|W|mV|V|ppm)(?![\\p{L}\\d])",
    )
}
