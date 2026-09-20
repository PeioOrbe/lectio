package app.lectio.qgen.api

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.TextSegmentRecord

/**
 * Para qué se piden las preguntas. **Determina qué generadores son admisibles**, y por eso es un
 * parámetro y no un ajuste: es la regla de oro de docs/06 §1 y la regla 8 de `CLAUDE.md`.
 *
 * Una línea base, una transferencia o un experimento se comparan entre sí, y comparar exige ítems
 * de dificultad conocida y estable. Mezclar calidades dentro de una comparación es la forma más
 * rápida de obtener una conclusión falsa.
 */
enum class Purpose {
    BASELINE,
    TRANSFER_TEST,
    EXPERIMENT,
    TRAINING,
    ;

    /** Solo el corpus curado y solo una variante no usada (docs/06 §1). */
    val requiresCurated: Boolean get() = this != TRAINING
}

/**
 * Los cuatro generadores de docs/06, por su nombre guardado en `QuestionSetEntity.generatorId`.
 *
 * Están aquí y no en cada módulo porque quien los **lee** no puede depender de quien los escribe:
 * `:domain` distingue un conjunto curado de uno generado por este identificador, y no puede
 * nombrar a `:qgen:curated` (docs/02 §6). Cada generador declara el suyo a partir de aquí.
 */
object GeneratorIds {
    const val CURATED = "CURATED"
    const val LOCAL_HEURISTIC = "LOCAL_HEURISTIC"
    const val REMOTE_LLM = "REMOTE_LLM"
    const val ONDEVICE_LLM = "ONDEVICE_LLM"
}

/**
 * Lo que se le pide a un generador (docs/06 §1).
 *
 * [seed] no está en el esbozo del documento y es obligatoria aquí: los generadores heurísticos
 * sortean distractores y el orden de las opciones, y `CLAUDE.md` no admite aleatoriedad sin
 * semilla. La semilla se guarda con la sesión, así que un conjunto se puede volver a construir
 * exactamente igual meses después.
 */
data class QuestionSpec(
    /** Ítems que **puntúan**; la trampa de [includeTrapQuestion] va aparte y no cuenta aquí. */
    val count: Int = DEFAULT_COUNT,
    val typeDistribution: Map<QuestionType, Int> = DEFAULT_DISTRIBUTION,
    val optionCount: Int = DEFAULT_OPTIONS,
    val includeTrapQuestion: Boolean = true,
    val language: String = "es",
    val seed: Long = 0L,
) {
    init {
        require(count > 0) { "un conjunto sin ítems que puntúen no mide nada: $count" }
        require(optionCount >= 2) { "con menos de dos opciones no hay azar que corregir: $optionCount" }
    }

    companion object {
        /** docs/10 §77d: seis que puntúan más la trampa, que es lo que trae cada variante del corpus. */
        const val DEFAULT_COUNT = 6

        /** Las cuatro opciones de docs/10 §78b: el azar del 25 % es el que asume `corrected`. */
        const val DEFAULT_OPTIONS = 4

        /** El reparto que propone docs/06 §1. Un generador que no cubra un tipo lo declara. */
        val DEFAULT_DISTRIBUTION: Map<QuestionType, Int> = mapOf(
            QuestionType.LITERAL to 2,
            QuestionType.MAIN_IDEA to 1,
            QuestionType.INFERENCE to 2,
            QuestionType.DETAIL to 1,
        )
    }
}

/**
 * Un generador de preguntas (docs/06 §1). Los cuatro —curado, heurístico local, LLM remoto y LLM en
 * el dispositivo— implementan esto y **se eligen por política** —el `QuestionResolver` de `:domain`,
 * a partir del [Purpose]—, no a mano desde una pantalla.
 */
interface QuestionGenerator {
    /** Lo que se guarda en `QuestionSetEntity.generatorId`: identifica quién escribió los ítems. */
    val id: String

    /** Lo que se guarda en `generatorVersion`: al cambiar, un conjunto viejo se sabe viejo. */
    val version: String

    val qualityTier: QualityTier

    val requiresNetwork: Boolean

    val requiresDownload: Boolean

    /**
     * Devuelve `Result` y no null porque el motivo del fallo importa: sin red y «no salieron ítems
     * suficientes tras la puerta de calidad» se resuelven igual —pasar al siguiente generador—
     * pero se cuentan distinto.
     */
    suspend fun generate(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
    ): Result<GeneratedQuestionSet>

    fun canHandle(
        text: String,
        language: String,
    ): Boolean
}

/**
 * Por qué un generador no pudo. No es decoración: el resumen de la sesión dice «comprensión no
 * medida» y, debajo, cuál de estos fue, que es lo que distingue un fallo de configuración de un
 * texto que sencillamente no da para preguntas.
 */
sealed class GenerationFailure(message: String) : Exception(message) {

    /** El texto es demasiado corto, no está en el idioma, o le faltan los marcadores que pide el tipo. */
    class Unsuitable(reason: String) : GenerationFailure(reason)

    /**
     * Se generaron ítems, pero tras [QuestionQualityGate] no quedaron suficientes. Es el caso que
     * docs/06 §3.3 manda resolver con «sin medir» y no enseñando preguntas malas.
     */
    class NotEnoughItems(
        val accepted: Int,
        val needed: Int,
    ) : GenerationFailure("tras la puerta de calidad quedaron $accepted ítems de los $needed que hacen falta")

    /** No hay red, o el proveedor contestó mal. Solo lo usa `:qgen:remote`. */
    class Unavailable(reason: String) : GenerationFailure(reason)
}
