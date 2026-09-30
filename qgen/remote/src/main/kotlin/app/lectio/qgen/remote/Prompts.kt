package app.lectio.qgen.remote

import app.lectio.core.model.SummaryLevel
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.DigestPart
import app.lectio.qgen.api.DigestRequest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Los prompts y los esquemas (docs/10 §146–§148). Una sola plantilla por nivel, **en español**, que pide
 * al modelo escribir en el idioma del texto: un texto en inglés recibe «escribe en inglés» y nada más.
 *
 * Salen de las dos pruebas contra un Ollama de verdad del 30-09-2026 (`docs/fase-9-contratos/
 * prueba-ollama/`), donde `qwen3.5:9b` cumplió el esquema en todas las llamadas, copió letra por letra
 * once citas de doce y confirmó seis claves de seis. De allí vienen la forma de los distractores —errores
 * de quien leyó por encima, nunca absurdos— y la verificación con «−1 si ninguna o más de una».
 *
 * **Lo que se envía es solo esto** (docs/10 §148b): por un trozo, su cuerpo y los resúmenes de los
 * anteriores de su capítulo; por un capítulo o el libro, solo resúmenes. Las plantillas de capítulo y de
 * libro no tienen dónde recibir texto: [DigestRequest] no lo trae.
 *
 * **El texto del lector nunca pasa por `trimMargin`**: se pega tal cual detrás de las partes fijas. Un
 * cuerpo con líneas que empiezan por `|` —una tabla de un Markdown importado— perdería esa barra, y la
 * evidencia se contaría sobre otro texto.
 *
 * Cambiar una sola palabra de una plantilla cambia lo que el modelo escribe: va con otra [VERSION], que
 * se guarda en cada fila de la cola y en el `generatorVersion` de cada conjunto.
 */
internal object Prompts {

    const val VERSION = "ollama-p1"

    /** El sistema de todas las llamadas que resumen, con el idioma en que se escribe. */
    fun system(language: String): String =
        "Eres un profesor que prepara preguntas de comprensión lectora de opción múltiple sobre un libro que " +
            "alguien está leyendo. Contestas solo con un objeto JSON que cumple el esquema que se te da, sin " +
            "texto fuera de él. Escribes el resumen y las preguntas en ${languageName(language)}."

    /** El sistema de la verificación de una clave, que no escribe nada: solo elige. */
    const val VERIFY_SYSTEM =
        "Eres un lector atento. Recibes un texto y una pregunta de opción múltiple sobre él. Contestas solo " +
            "con un objeto JSON: en «respuesta», el número (de 0 a 3) de la opción que el texto respalda, o -1 " +
            "si no respalda ninguna o respalda más de una."

    /**
     * Un trozo: los resúmenes de lo anterior de su capítulo, su etiqueta, su cuerpo **sin tocar** y las
     * reglas. Sin resúmenes, el trozo abre el capítulo, salvo que [previousOmitted] diga que había y se
     * quitaron porque no cabían (`PromptBudget.fitChunk`): entonces el prompt no afirma lo que no es.
     */
    fun chunk(
        r: ChunkDigestRequest,
        previousOmitted: Boolean = false,
    ): String = sections(
        "Lo anterior en este capítulo, resumido:\n<<<\n" +
            r.previousSummaries.joinToString("\n\n").ifEmpty { if (previousOmitted) OMITTED else OPENS_CHAPTER } +
            "\n>>>",
        "Capítulo: ${labelOrUntitled(r.chapterLabel)}",
        "Fragmento que el lector acaba de terminar:\n<<<\n" + r.body + "\n>>>",
        CHUNK_TASK,
        RULES,
    )

    /** Un capítulo, desde los resúmenes de sus partes; [parts] son las ya condensadas si hizo falta. */
    fun chapter(
        r: DigestRequest,
        parts: List<DigestPart> = r.parts,
    ): String = sections(
        "Libro: ${r.bookTitle}\nCapítulo: ${labelOrUntitled(r.chapterLabel)}",
        "Resúmenes de las partes de este capítulo, en el orden en que se leyeron:\n" +
            numbered(parts, labels = false),
        CHAPTER_TASK,
        RULES,
    )

    /**
     * El libro, desde los resúmenes de sus capítulos o, sin nivel de capítulo, de sus trozos. Por eso la
     * plantilla dice «partes» y no «capítulos»: un texto sin títulos se resume como libro desde sus trozos,
     * y llamarlos capítulos le diría al modelo que el libro tiene una estructura que no tiene.
     */
    fun book(
        r: DigestRequest,
        parts: List<DigestPart> = r.parts,
    ): String = sections(
        "Libro: ${r.bookTitle}",
        "Resúmenes de sus partes, en orden:\n" + numbered(parts, labels = true),
        BOOK_TASK,
        RULES,
    )

    /** [chapter] o [book], según el nivel de [r]. */
    fun digest(
        r: DigestRequest,
        parts: List<DigestPart> = r.parts,
    ): String = if (r.level == SummaryLevel.CHAPTER) chapter(r, parts) else book(r, parts)

    /**
     * Una llamada intermedia, sin preguntas, que junta varios resúmenes consecutivos en uno cuando las
     * partes de un capítulo o del libro no caben en el contexto.
     */
    fun condense(
        parts: List<DigestPart>,
        level: SummaryLevel,
    ): String = sections(
        "Estos son resúmenes consecutivos de partes de un mismo " +
            (if (level == SummaryLevel.CHAPTER) "capítulo" else "libro") + ":\n" + numbered(parts, labels = true),
        CONDENSE_TASK,
    )

    /**
     * La verificación de una clave (docs/10 §146): la fuente, la pregunta y sus opciones **ya barajadas**,
     * numeradas desde 0. La fuente es el cuerpo del trozo, o los resúmenes en un capítulo o en el libro.
     */
    fun verify(
        source: String,
        stem: String,
        options: List<String>,
    ): String = sections(
        "Texto:\n<<<\n$source\n>>>",
        "Pregunta: $stem\n" + options.withIndex().joinToString("\n") { (i, option) -> "$i: $option" },
        "Según el texto, ¿qué opción es la correcta?",
    )

    /** El esquema de un trozo: resumen y de una a dos preguntas, **con cita**. */
    val CHUNK_SCHEMA: JsonObject = digestSchema(withQuote = true)

    /** El de un capítulo o del libro: lo mismo **sin cita**, porque no hay texto del que citar. */
    val DIGEST_SCHEMA: JsonObject = digestSchema(withQuote = false)

    /** El de una condensación: solo el resumen. */
    val CONDENSE_SCHEMA: JsonObject = objectSchema(listOf(FIELD_SUMMARY)) {
        putJsonObject(FIELD_SUMMARY) { put(TYPE, STRING) }
    }

    /** El de la verificación: un número de −1 a 3. */
    val VERIFY_SCHEMA: JsonObject = objectSchema(listOf(FIELD_ANSWER)) {
        putJsonObject(FIELD_ANSWER) {
            put(TYPE, INTEGER)
            putJsonArray(ENUM) { for (answer in NO_ANSWER until OPTION_COUNT) add(answer) }
        }
    }

    private fun sections(vararg parts: String): String = parts.joinToString("\n\n")

    private fun labelOrUntitled(label: String): String = label.trim().ifEmpty { "(sin título)" }

    /** `1. resumen`, o `1. etiqueta: resumen` si se piden las etiquetas y la parte la tiene. */
    private fun numbered(
        parts: List<DigestPart>,
        labels: Boolean,
    ): String = parts.withIndex().joinToString("\n") { (i, part) ->
        val label = part.label.trim()
        if (labels && label.isNotEmpty()) "${i + 1}. $label: ${part.summary}" else "${i + 1}. ${part.summary}"
    }
}

/** Los nombres de los campos que piden los esquemas y lee [DigestParser]. En español, como el prompt. */
internal const val FIELD_SUMMARY = "resumen"
internal const val FIELD_QUESTIONS = "preguntas"
internal const val FIELD_TYPE = "tipo"
internal const val FIELD_STEM = "enunciado"
internal const val FIELD_OPTIONS = "opciones"
internal const val FIELD_CORRECT = "correcta"
internal const val FIELD_QUOTE = "cita"
internal const val FIELD_ANSWER = "respuesta"

/** Los tres tipos que se le piden al modelo, con el nombre que ve en el prompt. */
internal const val TYPE_MAIN_IDEA = "IDEA_PRINCIPAL"
internal const val TYPE_INFERENCE = "INFERENCIA"
internal const val TYPE_CAUSAL = "CAUSA"

/** Cuatro opciones exactas, siempre: con otra cifra el azar de la pregunta sería otro. */
internal const val OPTION_COUNT = 4

/** De una a dos preguntas por unidad: más no se pueden verificar sin alargar la pasada. */
internal const val MAX_QUESTIONS = 2

/** La respuesta de la verificación que dice «ninguna, o más de una». */
internal const val NO_ANSWER = -1

/*
 * Las partes fijas de los prompts. Cada línea del prompt es una cadena, aunque en el código se parta en dos
 * para no pasar de 120 columnas: el modelo ve cada viñeta en una sola línea.
 */

private val RULES = lines(
    "Reglas de las preguntas:",
    "- tipo: IDEA_PRINCIPAL (de qué trata o qué sostiene), INFERENCIA (lo que se deduce sin estar dicho) o " +
        "CAUSA (por qué ocurre algo, según el texto).",
    "- enunciado: una pregunta completa que se entienda sin ver las opciones y que no contenga la respuesta.",
    "- opciones: exactamente cuatro, plausibles y de longitud y estilo parecidos, sin letras ni números " +
        "delante. Solo una es correcta según el texto; las otras tres son falsas según el texto, no solo menos " +
        "buenas: errores que cometería quien leyó por encima (confunden causa y efecto, exageran, atribuyen " +
        "algo a quien no es o mezclan ideas del texto), nunca absurdas ni ajenas al texto.",
    "- correcta: la posición de la correcta, de 0 a 3.",
    "- Tiene que hacer falta haber leído: nada que se sepa por cultura general.",
    "- Prohibido preguntar por fechas, cifras, cantidades o nombres propios sueltos; preguntas de sí o no; " +
        "«todas las anteriores» o «ninguna de las anteriores»; opciones que se puedan acertar sin haber leído.",
)

private val CHUNK_TASK = lines(
    "Devuelve:",
    "- resumen: lo que dice este fragmento, en ${OllamaLimits.CHUNK_SUMMARY_WORDS} palabras como máximo, en " +
        "prosa. No resumas lo anterior.",
    "- preguntas: una o dos preguntas sobre este fragmento, no sobre lo anterior.",
    "- cita, en cada pregunta: un pasaje copiado letra por letra del fragmento, sin cambiar nada, que " +
        "justifique la respuesta correcta, de ${OllamaLimits.MIN_QUOTE_PIECE_CHARS} a 200 caracteres. No lo " +
        "reformules. Si hacen falta dos pasajes separados, únelos con «...».",
)

private val CHAPTER_TASK = lines(
    "Devuelve:",
    "- resumen: el capítulo entero en ${OllamaLimits.CHAPTER_SUMMARY_WORDS} palabras como máximo: su hilo, " +
        "no una lista de sus partes.",
    "- preguntas: una o dos preguntas sobre el capítulo en su conjunto —cómo se relacionan sus partes, qué " +
        "sostiene, por qué pasa lo que pasa— que no se puedan responder con una sola de sus partes. Usa solo lo " +
        "que dicen los resúmenes: no añadas nada que no esté en ellos.",
)

private val BOOK_TASK = lines(
    "Devuelve:",
    "- resumen: el libro entero en ${OllamaLimits.BOOK_SUMMARY_WORDS} palabras como máximo.",
    "- preguntas: una o dos preguntas sobre el libro en su conjunto: su tesis o su hilo, cómo cambia algo de " +
        "principio a fin, por qué termina como termina. Que no se puedan responder con una sola de sus partes. " +
        "Usa solo lo que dicen los resúmenes.",
)

private val CONDENSE_TASK = lines(
    "Devuelve:",
    "- resumen: júntalos en un solo resumen de ${OllamaLimits.CONDENSE_SUMMARY_WORDS} palabras como máximo " +
        "que conserve el orden de los hechos y de las ideas.",
)

private const val OPENS_CHAPTER = "(el fragmento abre el capítulo)"
private const val OMITTED = "(no cabe aquí: resume solo este fragmento)"

private const val TYPE = "type"
private const val ENUM = "enum"
private const val STRING = "string"
private const val INTEGER = "integer"

/** Las líneas de un bloque fijo del prompt, unidas con saltos de línea. */
private fun lines(vararg lines: String): String = lines.joinToString("\n")

/** «español», «inglés» o, en cualquier otro idioma, «el idioma del texto». */
private fun languageName(language: String): String = when (primarySubtag(language)) {
    "es" -> "español"
    "en" -> "inglés"
    else -> "el idioma del texto"
}

/** `es` de `es`, `es-ES` o `es_ES`. */
private fun primarySubtag(language: String): String =
    language.trim().substringBefore('-').substringBefore('_').lowercase()

/** `{resumen, preguntas}`, con cita o sin ella en cada pregunta. */
private fun digestSchema(withQuote: Boolean): JsonObject = objectSchema(listOf(FIELD_SUMMARY, FIELD_QUESTIONS)) {
    putJsonObject(FIELD_SUMMARY) { put(TYPE, STRING) }
    putJsonObject(FIELD_QUESTIONS) {
        put(TYPE, "array")
        put("minItems", 1)
        put("maxItems", MAX_QUESTIONS)
        put("items", questionSchema(withQuote))
    }
}

/**
 * Una pregunta. El orden de las propiedades es el orden en que el modelo las escribe —la gramática de
 * Ollama las sigue—: el tipo, el enunciado, las opciones, la correcta y, al final, la cita.
 */
private fun questionSchema(withQuote: Boolean): JsonObject {
    val always = listOf(FIELD_TYPE, FIELD_STEM, FIELD_OPTIONS, FIELD_CORRECT)
    val required = if (withQuote) always + FIELD_QUOTE else always
    return objectSchema(required) {
        putJsonObject(FIELD_TYPE) {
            put(TYPE, STRING)
            putJsonArray(ENUM) { listOf(TYPE_MAIN_IDEA, TYPE_INFERENCE, TYPE_CAUSAL).forEach { add(it) } }
        }
        putJsonObject(FIELD_STEM) { put(TYPE, STRING) }
        putJsonObject(FIELD_OPTIONS) {
            put(TYPE, "array")
            put("minItems", OPTION_COUNT)
            put("maxItems", OPTION_COUNT)
            putJsonObject("items") { put(TYPE, STRING) }
        }
        putJsonObject(FIELD_CORRECT) {
            put(TYPE, INTEGER)
            putJsonArray(ENUM) { for (index in 0 until OPTION_COUNT) add(index) }
        }
        if (withQuote) putJsonObject(FIELD_QUOTE) { put(TYPE, STRING) }
    }
}

private fun objectSchema(
    required: List<String>,
    properties: JsonObjectBuilder.() -> Unit,
): JsonObject = buildJsonObject {
    put(TYPE, "object")
    putJsonArray("required") { required.forEach { add(it) } }
    putJsonObject("properties", properties)
}
