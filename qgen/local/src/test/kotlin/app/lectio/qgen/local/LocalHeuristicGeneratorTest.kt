package app.lectio.qgen.local

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.GenerationFailure
import app.lectio.qgen.api.QuestionQualityGate
import app.lectio.qgen.api.QuestionSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random

/**
 * El generador local completo (docs/06 §3). Lo que se comprueba aquí no es que las preguntas sean
 * buenas —eso no se puede comprobar a máquina, que es el argumento entero de docs/06 §2.3— sino
 * que cumple lo que promete: que no inventa tipos que no sabe hacer, que declara los que faltan,
 * que todo lo que sale pasa la puerta y que la semilla lo hace reproducible.
 */
class LocalHeuristicGeneratorTest : StringSpec({

    val text = PASSAGE.trim()
    val segment = wholeTextSegment(text)
    val generator = LocalHeuristicGenerator()
    val spec = QuestionSpec(seed = 20260920L)

    suspend fun generate(s: QuestionSpec = spec) = generator.generate(text, segment, s)

    "sobre prosa española corriente sale un conjunto de calidad C" {
        val set = generate().getOrThrow()

        set.qualityTier shouldBe QualityTier.C
        set.generatorId shouldBe LocalHeuristicGenerator.ID
        set.segmentHash shouldBe segment.contentHash
    }

    "todo lo que sale ha pasado la puerta de calidad, sin excepción" {
        val set = generate().getOrThrow()

        set.questions.forEach { q ->
            withClue("«${q.stem.take(40)}…» → ${QuestionQualityGate.reject(q)}") {
                QuestionQualityGate.accept(q) shouldBe true
            }
        }
    }

    "no se inventa inferencia, y por eso la declara como lo que falta" {
        // docs/06 §3.2: es preferible no tener el tipo a tenerlo mal, pero callarlo sería enseñar
        // un porcentaje que no mide lo que el usuario cree.
        val set = generate().getOrThrow()

        set.questions.map { it.type } shouldNotBe listOf(QuestionType.INFERENCE)
        set.questions.forEach { it.type shouldBeIn LOCAL_TYPES }
        set.missingTypes shouldContainKey QuestionType.INFERENCE
        set.missingTypes[QuestionType.INFERENCE] shouldBe 2
    }

    "el reparto pedido manda: la idea principal y la frase alterada entran cuando existen, y el cloze rellena" {
        val set = generate().getOrThrow()
        // la idea principal no depende de la semilla salvo en el orden de sus opciones
        val draft = Draft(text, sentencesOfPassage(text), optionCount = 4, random = Random(1L))
        val mainIdeaAvailable = MainIdeaGenerator.generate(draft, 1).count { QuestionQualityGate.accept(it) }

        set.questions.count { it.type == QuestionType.MAIN_IDEA } shouldBe minOf(1, mainIdeaAvailable)
        // los dos literales pedidos, y lo que la inferencia deja libre repartido entre el orden y el detalle:
        // nunca cuatro veces la misma pregunta
        set.questions.count { it.type == QuestionType.LITERAL && !it.isTrap } shouldBe 2
        set.questions.count { it.type == QuestionType.CAUSAL } shouldBeGreaterThanOrEqual 1
        set.questions.count { it.type == QuestionType.DETAIL } shouldBeGreaterThanOrEqual 2
        // y va la última de las que puntúan: sus cuatro frases enteras no delatan ningún hueco anterior
        val scoring = set.questions.filterNot { it.isTrap }
        val mainIdeaAt = scoring.indexOfFirst { it.type == QuestionType.MAIN_IDEA }
        if (mainIdeaAt >= 0) mainIdeaAt shouldBe scoring.lastIndex
    }

    "la trampa sale una sola vez y fuera del porcentaje" {
        val set = generate().getOrThrow()

        set.questions.count { it.isTrap } shouldBe 1
        set.trap!!.correct shouldBe TrapGenerator.NONE_OF_THEM
        withClue("los que puntúan son los que van al denominador de docs/06 §6") {
            set.scoring.size shouldBeGreaterThanOrEqual LocalHeuristicGenerator.MIN_SCORING_ITEMS
        }
    }

    "sin trampa pedida, no hay trampa" {
        val set = generate(spec.copy(includeTrapQuestion = false)).getOrThrow()

        set.questions.none { it.isTrap } shouldBe true
        set.trap shouldBe null
    }

    "la misma semilla da exactamente el mismo conjunto, meses después" {
        // `CLAUDE.md`: nada de aleatoriedad sin semilla. Un conjunto que no se puede reconstruir
        // no se puede volver a puntuar si mañana cambia la fórmula.
        val uno = generate().getOrThrow()
        val otro = generate().getOrThrow()

        uno shouldBe otro
    }

    "y otra semilla da otro conjunto: no está fijo por accidente" {
        val uno = generate().getOrThrow()
        val otro = generate(spec.copy(seed = 7L)).getOrThrow()

        uno shouldNotBe otro
    }

    "un trozo demasiado corto no da preguntas, y lo dice con ese motivo" {
        val corto = "Llovía. Se fue."
        val fallo = generator.generate(corto, wholeTextSegment(corto), spec).exceptionOrNull()

        fallo.shouldBeInstanceOf<GenerationFailure.Unsuitable>()
    }

    "un texto sin prosa tampoco, y entonces el bloque sale «sin medir»" {
        // docs/06 §3.3: una sesión sin medida es honesta; una con medida falsa envenena el
        // adaptativo durante semanas.
        val listado = List(60) { "elemento $it" }.joinToString("\n")
        val fallo = generator.generate(listado, wholeTextSegment(listado), spec).exceptionOrNull()

        fallo.shouldBeInstanceOf<GenerationFailure>()
    }

    "no dice saber inglés" {
        generator.canHandle(text, "en") shouldBe false
        generator.canHandle(text, "es") shouldBe true
    }
}) {
    private companion object {
        /** Los cuatro tipos que docs/06 §6 le reconoce al generador B, y ninguno más. */
        val LOCAL_TYPES = listOf(
            QuestionType.LITERAL,
            QuestionType.DETAIL,
            QuestionType.CAUSAL,
            QuestionType.MAIN_IDEA,
        )
    }
}
