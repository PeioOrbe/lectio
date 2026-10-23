package app.lectio.engine.drills.stimulus

import app.lectio.engine.drills.Fixtures
import app.lectio.engine.drills.SeededDraws
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

/** Las falsas parecidas de las preguntas de elegir (docs/04 §8.1, G919). */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class SimilarWordsTest : StringSpec({
    val config = PropTestConfig(iterations = 300)
    val pool = Fixtures.POOL

    /** Las palabras del conjunto que empiezan y acaban como [like], de su longitud, sin ella. */
    fun frameOf(like: String) = pool.ofLength(like.length..like.length)
        .filter { it != like && it.first() == like.first() && it.last() == like.last() }

    "la silueta: suben las astas y las marcas, bajan las colas, lo demás es cuerpo" {
        SimilarWords.envelope("casa") shouldBe "xxxx"
        SimilarWords.envelope("lobo") shouldBe "AxAx"
        SimilarWords.envelope("playa") shouldBe "DAxDx"
        SimilarWords.envelope("árbol") shouldBe "AxAxA"
        SimilarWords.envelope("año") shouldBe "xAx"
    }

    "sin tildes: «está» es «esta», y «año» es «ano»" {
        SimilarWords.bare("está") shouldBe "esta"
        SimilarWords.bare("año") shouldBe "ano"
        SimilarWords.bare("pingüino") shouldBe "pinguino"
        SimilarWords.bare("casa") shouldBe "casa"
    }

    "las falsas son distintas, de la longitud de la correcta, y nunca ella, lo excluido ni su gemela sin tildes" {
        checkAll(config, Arb.long(), Arb.element(pool.words), Arb.int(1..3)) { seed, like, count ->
            val exclude = pool.words.filter { it.hashCode() % 7 == 0 }.toSet()
            val foils = SimilarWords.choose(like, exclude, pool, count, SeededDraws(seed))
            foils.size shouldBe count
            foils.distinct().size shouldBe count
            // de la longitud de la correcta mientras el conjunto dé para ello; si no, la horquilla se abre
            val sameLength = pool.ofLength(like.length..like.length).filter { it != like && it !in exclude }
            foils.forAll { foil ->
                if (sameLength.size >= count) foil.length shouldBe like.length
                (foil != like).shouldBeTrue()
                exclude shouldNotContain foil
                (SimilarWords.bare(foil) != SimilarWords.bare(like)).shouldBeTrue()
            }
        }
    }

    "con bastantes palabras del marco, las falsas empiezan y acaban como la correcta" {
        // en el conjunto de prueba, «casa» tiene marco de sobra: c…a de cuatro letras
        frameOf("casa").size shouldBeGreaterThan 3
        checkAll(config, Arb.long()) { seed ->
            val foils = SimilarWords.choose("casa", emptySet(), pool, 3, SeededDraws(seed))
            foils.forAll { foil ->
                foil.first() shouldBe 'c'
                foil.last() shouldBe 'a'
            }
        }
    }

    "los peldaños van juntos: sin marco para las tres, las tres comparten la primera letra; sin eso, la última" {
        // «vino»: v…o de cuatro letras solo tiene «vaso», así que el marco no da para tres y baja al peldaño
        // de la primera letra, donde «vida», «vaso» y «voz» no llegan a tres de cuatro letras… sigue bajando
        val like = "vino"
        frameOf(like).size shouldBe 1
        val sameFirst = pool.ofLength(4..4).filter { it != like && it.first() == 'v' }
        val sameLast = pool.ofLength(4..4).filter { it != like && it.last() == 'o' }
        checkAll(config, Arb.long()) { seed ->
            val foils = SimilarWords.choose(like, emptySet(), pool, 3, SeededDraws(seed))
            withClue("$foils con ${sameFirst.size} que empiezan por v y ${sameLast.size} que acaban en o") {
                when {
                    sameFirst.size >= 3 -> foils.forAll { it.first() shouldBe 'v' }
                    sameLast.size >= 3 -> foils.forAll { it.last() shouldBe 'o' }
                    else -> foils.forAll { it.length shouldBe 4 }
                }
            }
        }
    }

    "dentro del peldaño, las falsas salen de las de silueta más parecida" {
        // un marco c…a de diez palabras: cinco de cuerpo entero como «casa» (xxxx) y cinco con un asta o una
        // cola. Las tres falsas se sortean entre las seis mejores —las cinco iguales y una de las otras—, así
        // que en ningún sorteo puede haber más de una con asta o cola
        val like = "casa"
        val perfect = listOf("cosa", "cena", "cera", "cima", "cuna")
        val imperfect = listOf("capa", "cada", "cola", "cita", "copa")
        val framed = WordPool("marco", listOf(like) + perfect + imperfect + listOf("mesa", "rosa", "pasa"))
        perfect.forAll { SimilarWords.envelope(it) shouldBe SimilarWords.envelope(like) }
        imperfect.forAll { (SimilarWords.envelope(it) != SimilarWords.envelope(like)).shouldBeTrue() }
        var drawnImperfect = 0
        checkAll(config, Arb.long()) { seed ->
            val foils = SimilarWords.choose(like, emptySet(), framed, 3, SeededDraws(seed))
            foils.forAll { it shouldBeIn perfect + imperfect }
            val withStroke = foils.count { it in imperfect }
            (withStroke <= 1).shouldBeTrue()
            drawnImperfect += withStroke
        }
        // y alguna de las otras sale: las seis mejores incluyen una, no son las cinco iguales a secas
        drawnImperfect shouldBeGreaterThan 0
    }

    "misma semilla, mismas falsas; y el sorteo cambia cuáles de las parecidas salen" {
        val a = SimilarWords.choose("casa", emptySet(), pool, 3, SeededDraws(5L))
        val b = SimilarWords.choose("casa", emptySet(), pool, 3, SeededDraws(5L))
        a shouldBe b
        val variants = (1L..40L).map { SimilarWords.choose("casa", emptySet(), pool, 3, SeededDraws(it)).toSet() }
        variants.distinct().size shouldBeGreaterThan 1
    }

    "sin palabras de la longitud, la horquilla se abre; sin palabras, falla" {
        val tiny = WordPool("diminuto", listOf("sol", "mar", "luz", "casa", "mesa", "pato"))
        val foils = SimilarWords.choose("sol", emptySet(), tiny, 3, SeededDraws(1L))
        foils.size shouldBe 3
        foils shouldNotContain "sol"
        shouldThrow<IllegalArgumentException> { SimilarWords.choose("sol", emptySet(), tiny, 6, SeededDraws(1L)) }
        SimilarWords.choose("sol", emptySet(), tiny, 0, SeededDraws(1L)) shouldBe emptyList()
    }

    "lo que ya está en pantalla no sale entre las falsas" {
        val onScreen = frameOf("casa").take(2).toSet()
        onScreen.size shouldBe 2
        checkAll(config, Arb.long()) { seed ->
            val foils = SimilarWords.choose("casa", onScreen, pool, 3, SeededDraws(seed))
            onScreen.forAll { foils shouldNotContain it }
        }
        // y la correcta tampoco, aunque el conjunto la tenga dos veces con otra tilde
        val twins = WordPool("gemelas", listOf("está", "esta", "pasa", "cosa", "mesa", "rosa", "casa"))
        val foils = SimilarWords.choose("está", emptySet(), twins, 3, SeededDraws(1L))
        foils shouldNotContain "esta"
        foils shouldContain "pasa"
    }
})
