package app.lectio.core.model.corpus

import app.lectio.core.model.QuestionType
import app.lectio.core.model.TextGenre
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * El formato de un fichero del corpus curado (docs/06 §2.2), cerrado el 20-09-2026 al abrir la
 * fase 3. Un fichero JSON por texto, con su cuerpo y sus conjuntos de preguntas.
 *
 * Vive en `:core:model` y no en la herramienta que lo valida porque lo leen los dos: el validador
 * de `:tools:corpus-authoring` y el cargador de `:data:corpus`, y este último no puede depender de
 * aquel (`forbidProjectDependencies`). Escribir las clases dos veces sería escribir dos formatos.
 *
 * **Lo que no está aquí, a propósito:** `wordCount` y `difficultyScore`. Los mide
 * `:engine:difficulty` al cargar y se guardan con `ImportProvenance.DIFFICULTY_FORMULA`, que dice
 * con qué fórmula salieron. En el piloto valían `0` con una nota `_pendiente`, y un 0 no se
 * distingue de una medida real: sacarlos del formato quita el problema en vez de buscarle centinela.
 *
 * **Unidad de los offsets:** índices de `String` de Kotlin, que es lo que devuelve `Token.start` y
 * lo que consume `String.substring`. Para que «índice de String» y «carácter» no puedan separarse
 * nunca, el corpus no admite puntos de código fuera del BMP; lo comprueba el validador.
 */
@Serializable
data class CorpusText(
    /** Vale [CORPUS_SCHEMA_VERSION]. Una versión mayor se rechaza entera en vez de leerse a medias. */
    val schemaVersion: Int,
    /**
     * Sube con cualquier cambio de enunciado, opción, `correctIndex`, offset o tipo. Viaja a
     * `question_set.generatorVersion` como `"{schemaVersion}.{revision}"`, así que el cargador sabe
     * si un conjunto ya guardado quedó atrás.
     *
     * [text] **no cambia nunca** dentro de un mismo [id]: los offsets y las sesiones apuntan a él.
     * Si hay que cambiar el cuerpo, es otro texto y otro identificador.
     */
    val revision: Int,
    /** `{pre}-{NNN}`: tres letras del género ([CorpusSchema.prefixOf]) y tres cifras. Único e inmutable. */
    val id: String,
    val title: String,
    /** `null` en un texto propio o anónimo. La clave es obligatoria: el nulo se escribe. */
    val author: String?,
    /**
     * No es una etiqueta de biblioteca: el adaptativo mantiene estado por modo × género (docs/04 §6)
     * y `ExperimentRunner` empareja textos por dificultad **dentro** del género (docs/08 §3.1).
     */
    val genre: TextGenre,
    /** En la v1, solo `"es"`: el silabeador, el INFLESZ y la lista de frecuencias lo son. */
    val language: String,
    val license: CorpusLicense,
    /** La línea que hay que enseñar. En un texto propio, «Escrito para el corpus de Lectio». */
    val attribution: String,
    /**
     * Obligatoria la clave; no nula cuando [license] no es [CorpusLicense.PROPIO]. El fichero
     * original no se copia (docs/10 §28a), así que sin la URL la licencia no se puede volver a
     * comprobar.
     */
    val sourceUrl: String?,
    /** `null` = se puede entrenar con él. Ver [CorpusReservation]. */
    val reservedFor: CorpusReservation? = null,
    /** Para quien redacta. El cargador la ignora. Aquí iba el `_pendiente` del piloto. */
    val notes: String? = null,
    /**
     * El cuerpo entero, **verbatim**: no pasa por ningún limpiador ni por ninguna normalización, que
     * es lo que mantiene válidos los offsets. Párrafos separados por una línea en blanco, ningún
     * salto suelto, tipografía española.
     */
    val text: String,
    /** `A` y `B` en el MVP, en ese orden y sin repetir. La `C` es de la fase 7 (docs/10 §177d). */
    val questionSets: List<CorpusQuestionSet>,
)

/**
 * Un conjunto paralelo de preguntas sobre el mismo texto (docs/06 §2.1).
 *
 * **Qué consume cada medida** (docs/10 §77d): una sesión de entrenamiento gasta **un** conjunto, y
 * una medida comparable —línea base, transferencia o experimento— gasta **dos del mismo texto**,
 * porque son 10–12 ítems. Por eso un texto que se haya usado para entrenar ya no sirve para una
 * medida comparable, y por eso existe [CorpusText.reservedFor].
 */
@Serializable
data class CorpusQuestionSet(
    /** `"A"`, `"B"` o `"C"`. */
    val variant: String,
    /**
     * Quién hizo los tres filtros de docs/06 §2.3. Es lo único que sostiene la etiqueta de calidad A:
     * sin este campo la etiqueta sería una afirmación sin respaldo (docs/06 §2.4). Un borrador no lo
     * lleva —por eso es nulable en el tipo, para poder validarlo— y el cargador no lo acepta.
     */
    val reviewedBy: String? = null,
    /** `YYYY-MM-DD`. Con [CorpusText.revision] dice si la revisión es posterior al último cambio. */
    val reviewedAt: String? = null,
    /**
     * SHA-256 en minúsculas del cuerpo revisado. Obligatorio si hay [reviewedBy]: es lo que convierte
     * «el texto no cambia nunca» en algo comprobable. Si alguien toca el cuerpo, los offsets se
     * desplazan y la revisión hecha «con el texto delante» deja de valer; con la huella, eso es un
     * error del validador en vez de un silencio.
     */
    val textSha256: String? = null,
    /** Siete: los seis que puntúan, uno de cada tipo, y la trampa al final. */
    val questions: List<CorpusQuestion>,
)

/**
 * Un ítem. Cuatro opciones (docs/10 §75b): el azar al 25 % es la *k* que descuenta la corrección
 * por azar de docs/04 §7.1.
 */
@Serializable
data class CorpusQuestion(
    /** `{textId}-{variant}-{n}`, con `n` de 1 a 7 coincidiendo con la posición. */
    val id: String,
    /**
     * Los seis que puntúan son **uno de cada** [QuestionType]: así Σpesos vale 7,3 en todo el corpus
     * y la comprensión es comparable entre textos sin renormalizar. La trampa declara el tipo que
     * tendría si puntuara.
     */
    val type: QuestionType,
    /**
     * La pregunta trampa de docs/06 §3.1 punto 6: su respuesta correcta es que eso no aparecía en el
     * texto. Va a `QuestionEntity.isTrap` y queda **fuera** del numerador y del denominador de la
     * comprensión; sale aparte, como aviso de adivinanza (docs/10 §78b).
     *
     * Es un campo y no un séptimo valor de [QuestionType] para no tocar la tabla de pesos de
     * docs/06 §6 ni el enum que persiste Room.
     */
    val trap: Boolean = false,
    val stem: String,
    val options: List<String>,
    val correctIndex: Int,
    /**
     * Dónde está la respuesta, en `[sourceCharStart, sourceCharEnd)` **del cuerpo de este fichero**
     * (`CorpusText.text`, verbatim y sin normalizar). Los dos o ninguno.
     * Obligatorios en `LITERAL`, `DETAIL`, `INFERENCE`, `CAUSAL` y `RETENTION`; opcionales en
     * `MAIN_IDEA`, que puede apuntar a un tramo largo o no apuntar, porque la idea central no está
     * en ninguna frase suelta; **prohibidos** si [trap] es cierto, porque una trampa con evidencia es
     * una contradicción por construcción.
     *
     * Un texto del corpus se carga como **un solo trozo que empieza en 0** (`ImportCuratedText`), así
     * que estos offsets son ya los del cuerpo del trozo, que es la convención que comparten los dos
     * orígenes de preguntas (`GeneratedQuestion.sourceCharStart`).
     */
    val sourceCharStart: Int? = null,
    val sourceCharEnd: Int? = null,
    /**
     * El resultado del filtro 1 de docs/06 §2.3, y **la firma de una persona**: se rellena tras tapar
     * el texto e intentar responder. Ningún cálculo lo produce. Tiene que ser `false`; un `true` es
     * un ítem descartado, y el fichero no se carga con él dentro.
     */
    val answerableWithoutText: Boolean,
    /** Por qué este distractor. Ignorada al cargar. */
    val notes: String? = null,
)

/**
 * Lista cerrada, no texto libre: «verificar cada licencia» (docs/06 §2.1) solo es verificable si el
 * valor es uno de estos. `CC-BY-SA-4.0` queda fuera de la v1 a propósito, porque obliga a compartir
 * igual y eso afecta a cómo se distribuye el corpus.
 */
@Serializable
enum class CorpusLicense {
    /** Escrito para el corpus. Ni licencia que verificar ni procedencia que rastrear. */
    PROPIO,

    @SerialName("DOMINIO-PUBLICO")
    DOMINIO_PUBLICO,

    @SerialName("CC0-1.0")
    CC0_1_0,

    @SerialName("CC-BY-4.0")
    CC_BY_4_0,

    /** Texto legal español, reutilizable (docs/06 §2.1). */
    BOE,
}

/** Para qué se guarda un texto con el que **no** se puede entrenar. */
@Serializable
enum class CorpusReservation {
    /**
     * La prueba de transferencia 3 mide «género no entrenado» (docs/08 §4.1): si se entrena con él,
     * deja de medir lo que dice medir. Es el caso del jurídico (docs/06 §2.5).
     */
    TRANSFER,

    /**
     * La línea base doble de docs/10 §84b y §85b pide dos textos por ronda y dos rondas: cuatro
     * textos que no se pueden haber leído antes, y con sus dos conjuntos sin gastar. Si el fichero no
     * lo dijera, `QuestionResolver` se los daría a una sesión de entrenamiento y la segunda ronda
     * —la que mide el efecto de práctica— se quedaría sin textos vírgenes justo a los siete días.
     */
    BASELINE,
}

/** La versión del formato que entiende este código. */
const val CORPUS_SCHEMA_VERSION = 1

@Suppress("MagicNumber") // los rangos de palabras por género son los de docs/06 §2.1
object CorpusSchema {
    /**
     * Estricto a propósito: `ignoreUnknownKeys` se queda en `false`, que es lo que convierte un
     * `"tramp": true` mal tecleado en un fallo ruidoso en vez de en una trampa que puntúa. Y
     * `explicitNulls` también, para que «ausente» y «nulo» signifiquen cosas distintas: es lo que
     * sostiene la regla de que `sourceUrl` no puede faltar cuando la licencia no es propia.
     */
    val json: Json = Json {
        prettyPrint = false
        ignoreUnknownKeys = false
        explicitNulls = true
    }

    /** Los tres caracteres con los que empieza el identificador de un texto de cada género. */
    private val PREFIXES: Map<TextGenre, String> = mapOf(
        TextGenre.NARRATIVA_SENCILLA to "nar",
        TextGenre.DIVULGACION to "div",
        TextGenre.ENSAYO to "ens",
        TextGenre.ACADEMICO to "aca",
        TextGenre.TECNICO to "tec",
        TextGenre.JURIDICO to "jur",
        TextGenre.FILOSOFIA to "fil",
        TextGenre.LITERATURA to "lit",
        TextGenre.NOTICIAS to "not",
        TextGenre.CIENTIFICO to "cie",
    )

    /**
     * Los rangos de docs/06 §2.1. No son una preferencia de estilo: son lo que hace que un bloque de
     * línea base dure parecido entre géneros y lo que `ExperimentRunner` supone al emparejar textos.
     * Viven aquí, y no en el validador, porque el cargador también tiene que poder comprobarlos.
     */
    private val WORD_RANGES: Map<TextGenre, IntRange> = mapOf(
        TextGenre.NARRATIVA_SENCILLA to 400..600,
        TextGenre.DIVULGACION to 500..700,
        TextGenre.ENSAYO to 600..800,
        TextGenre.ACADEMICO to 600..900,
        TextGenre.TECNICO to 500..700,
        TextGenre.JURIDICO to 400..600,
        TextGenre.FILOSOFIA to 500..700,
        TextGenre.LITERATURA to 500..700,
        TextGenre.NOTICIAS to 300..500,
        TextGenre.CIENTIFICO to 600..900,
    )

    /**
     * Por debajo de esto el texto no da para seis ítems y una trampa, sea cual sea el género: es un
     * error, no un aviso. El rango del género, más estrecho, avisa.
     */
    const val MIN_WORDS = 200

    /**
     * Seis que puntúan por conjunto, uno de cada tipo. Una sesión corta que lee un texto del corpus
     * pregunta estas seis y no cuatro (docs/fase-6-diseno.md §3.2): con cuatro, la variante quedaría
     * gastada con dos ítems sin preguntar.
     */
    const val SCORING_QUESTIONS_PER_SET = 6

    /** Siete por conjunto: seis que puntúan y una trampa (docs/10 §77d y §78b). */
    const val QUESTIONS_PER_SET = SCORING_QUESTIONS_PER_SET + 1

    /** Cuatro opciones (docs/10 §75b). */
    const val OPTIONS_PER_QUESTION = 4

    /** Σ de los pesos de los seis tipos de docs/06 §6, con la trampa fuera. */
    const val WEIGHT_SUM = 7.3

    fun prefixOf(genre: TextGenre): String = requireNotNull(PREFIXES[genre]) { "sin prefijo: $genre" }

    /** El género que anuncia un identificador, o `null` si el prefijo no es de ninguno. */
    fun genreOfId(id: String): TextGenre? {
        val prefix = id.substringBefore('-', missingDelimiterValue = "")
        return PREFIXES.entries.firstOrNull { it.value == prefix }?.key
    }

    fun wordRange(genre: TextGenre): IntRange = requireNotNull(WORD_RANGES[genre]) { "sin rango: $genre" }

    /**
     * Lee un fichero del corpus. Lanza si el JSON no encaja en el esquema —claves desconocidas
     * incluidas— o si la versión es posterior a la que este código entiende.
     */
    fun parse(source: String): CorpusText {
        val doc = json.decodeFromString(CorpusText.serializer(), source)
        require(doc.schemaVersion in 1..CORPUS_SCHEMA_VERSION) {
            "schemaVersion ${doc.schemaVersion}: este código entiende hasta la $CORPUS_SCHEMA_VERSION"
        }
        return doc
    }
}
