package app.lectio.qgen.local

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer

/**
 * Prosa española con lo que cada generador necesita: nombres propios, cifras de varios dígitos,
 * marcadores temporales y causales, una negación y tres párrafos. No sale del corpus curado a
 * propósito: el corpus es la medida y no debe filtrarse a los tests de un generador de calidad C.
 *
 * **Cada párrafo va en una sola línea.** Para el tokenizador cualquier salto es fin de párrafo
 * (docs/04 §1), y así llega el texto de verdad: la ingesta de la fase 2 ya unió los saltos que el
 * PDF metió a mitad de frase. Un texto de prueba plegado a ochenta columnas tendría once párrafos
 * y probaría otra cosa.
 */
internal val PASSAGE = listOf(
    "La estación de aforo del Duero registró en 1987 la crecida más alta del siglo. Marta García, " +
        "que dirigía entonces el servicio, recordaba que el agua llegó a la altura del segundo " +
        "escalón. Primero subió el caudal de los afluentes del norte, después cedió un dique menor " +
        "aguas arriba, y solo entonces se desbordó el canal de riego que atraviesa la vega.",
    "Aquel episodio cambió la manera de medir. Antes se anotaba el nivel una vez al día, porque " +
        "una lectura diaria bastaba para la contabilidad del riego. Desde entonces se registra cada " +
        "quince minutos, así que una crecida se ve formarse y no solo pasar. Elena Salas, la " +
        "ingeniera que propuso el cambio, calculó que la diferencia eran 42 horas de aviso.",
    "La vega de Tudela no recuperó su forma anterior. El limo depositado levantó el suelo doce " +
        "centímetros en las parcelas bajas, y el canal quedó por debajo de la cota que necesitaba. " +
        "En 2014, casi tres décadas más tarde, la confederación aceptó rehacer el trazado completo.",
).joinToString("\n")

internal fun tokensOf(text: String) = Tokenizer(SpanishProfile()).tokenize(text)

internal fun sentencesOfPassage(text: String = PASSAGE.trim()) = sentencesOf(tokensOf(text))

/** Un segmento que cubre todo el texto: lo que pide el generador para no recortar nada. */
internal fun wholeTextSegment(text: String) = TextSegmentRecord(
    id = "seg-1",
    textId = "txt-1",
    kind = SegmentKind.CHUNK,
    label = "",
    orderIndex = 0,
    charStart = 0,
    charEnd = text.length,
    contentHash = "hash-de-prueba",
    wordCount = text.split(Regex("\\s+")).size,
    syllableCount = 0,
    difficultyScore = 50.0,
    genreOverride = null,
    hasQuestionSet = false,
)
