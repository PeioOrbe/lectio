package app.lectio.engine.orp

import app.lectio.core.model.SplitMix64Random
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/** Las tablas de docs/04 §3.1, fila a fila. */
class OrpTest : StringSpec({
    fun word(n: Int) = "x".repeat(n)

    "centro geométrico: floor((n − 1) / 2)" {
        listOf(0 to 0, 1 to 0, 2 to 0, 3 to 1, 4 to 1, 5 to 2, 10 to 4, 19 to 9)
            .forAll { (n, i) -> Geometric.anchorIndex(word(n)) shouldBe i }
    }

    "a la izquierda del centro, por tramos" {
        listOf(0 to 0, 1 to 0, 2 to 1, 5 to 1, 6 to 2, 9 to 2, 10 to 3, 13 to 3, 14 to 4, 25 to 4)
            .forAll { (n, i) -> LeftOfCenter.anchorIndex(word(n)) shouldBe i }
    }

    "proporcional con p = 0,35 y tope 5" {
        // round(0,35 · (n − 1)), con la mitad hacia arriba: n = 11 → 3,5 → 4
        listOf(0 to 0, 1 to 0, 2 to 0, 3 to 1, 5 to 1, 6 to 2, 9 to 3, 11 to 4, 14 to 5, 15 to 5, 25 to 5)
            .forAll { (n, i) -> Proportional().anchorIndex(word(n)) shouldBe i }
    }

    "configurable: proporción más desplazamiento, dentro de la palabra y bajo el tope" {
        Custom(p = 0.35, offset = 1, maxIndex = 5).anchorIndex(word(6)) shouldBe 3
        Custom(p = 0.35, offset = -3, maxIndex = 5).anchorIndex(word(6)) shouldBe 0
        Custom(p = 0.35, offset = 4, maxIndex = 5).anchorIndex(word(6)) shouldBe 5
        Custom(p = 0.35, offset = 4, maxIndex = 9).anchorIndex(word(4)) shouldBe 3
        Custom(p = 0.35, offset = 0, maxIndex = 5).anchorIndex(word(1)) shouldBe 0
    }

    "el registro por id devuelve cada estrategia con sus parámetros" {
        val config = OrpConfig(proportion = 0.5, customOffset = 1, customMaxIndex = 3)
        OvpStrategy.byId(OrpStrategyId.GEOMETRIC, config) shouldBe Geometric
        OvpStrategy.byId(OrpStrategyId.LEFT_OF_CENTER, config) shouldBe LeftOfCenter
        OvpStrategy.byId(OrpStrategyId.PROPORTIONAL, config).anchorIndex(word(9)) shouldBe 4
        OvpStrategy.byId(OrpStrategyId.CUSTOM, config).anchorIndex(word(9)) shouldBe 3
        shouldThrow<IllegalArgumentException> { OvpStrategy.byId("SPRITZ", config) }
        shouldThrow<IllegalArgumentException> { OvpStrategy.byId(OrpStrategyId.AB, config) }
    }

    "por defecto: ORP apagado, proporcional con 0,35 y A/B de la proporcional contra el control" {
        OrpConfig() shouldBe OrpConfig(
            enabled = false,
            strategyId = OrpStrategyId.PROPORTIONAL,
            proportion = 0.35,
            customOffset = 0,
            customMaxIndex = 5,
            abStrategyA = OrpStrategyId.PROPORTIONAL,
            abStrategyB = OrpStrategyId.GEOMETRIC,
            abSeed = 0L,
        )
    }

    "una configuración imposible falla al crearse" {
        shouldThrow<IllegalArgumentException> { OrpConfig(proportion = Double.NaN) }
        shouldThrow<IllegalArgumentException> { OrpConfig(proportion = 1.5) }
        shouldThrow<IllegalArgumentException> { OrpConfig(customMaxIndex = -1) }
    }

    "los signos de apertura no desplazan el ancla: se calcula sobre la palabra desnuda (§45b)" {
        val text = "¿Comprensión? «Comprensión»"
        val tokens = Tokenizer().tokenize(text)
        val resolver = OrpResolver(OrpConfig(enabled = true), sentenceCount = 2)
        tokens.map { t -> resolver.anchorIndex(text.substring(t.start, t.end), t.kind, 0) } shouldContainExactly
            listOf(4, 4)
    }

    "con A/B, cada frase se lee entera con un brazo y se reconstruye con la semilla" {
        val config = OrpConfig(enabled = true, strategyId = OrpStrategyId.AB, abSeed = 42L)
        val resolver = OrpResolver(config, sentenceCount = 6)
        val arms = (0 until 6).map(resolver::arm)
        arms.chunked(2).forAll { pair -> pair.sorted() shouldBe listOf(0, 1) }
        OrpResolver(config, sentenceCount = 6).let { again -> (0 until 6).map(again::arm) } shouldBe arms
        (0 until 6).toList().forAll { s ->
            val expected = if (arms[s] == 1) Geometric else Proportional()
            resolver.anchorIndex("comprensión", Token.Kind.WORD, s) shouldBe expected.anchorIndex("comprensión")
        }
        OrpResolver(OrpConfig(enabled = true), sentenceCount = 1).arm(0) shouldBe -1
        (0 until 6).map(resolver::strategyIdFor) shouldBe arms.map {
            if (it == 1) OrpStrategyId.GEOMETRIC else OrpStrategyId.PROPORTIONAL
        }
        OrpResolver(OrpConfig(enabled = true), sentenceCount = 1).strategyIdFor(0) shouldBe OrpStrategyId.PROPORTIONAL
        OrpResolver(OrpConfig(enabled = false), sentenceCount = 1).strategyIdFor(0) shouldBe null
    }

    "el índice en el texto mostrado suma los signos de apertura" {
        OrpResolver.displayIndex("¿", 4) shouldBe 5
        OrpResolver.displayIndex("—¿", 4) shouldBe 6
        OrpResolver.displayIndex("", 2) shouldBe 2
        OrpResolver.displayIndex("«", OrpResolver.CENTERED) shouldBe OrpResolver.CENTERED
    }

    "índice de frase por token" {
        val tokens = Tokenizer().tokenize("Uno dos. Tres.\n***\nCuatro cinco")
        OrpResolver.sentenceIndices(tokens).toList() shouldContainExactly listOf(0, 0, 1, 1, 1, 1, 2, 2)
    }

    "encaje en píxeles: centrado ideal, ancla relajada y palabra que no cabe" {
        AnchorPlacement.place(
            glyphCenterPx = 40f,
            textWidthPx = 100f,
            anchorXPx = 150f,
            leftPx = 16f,
            rightPx = 384f,
        ).let {
            it.offsetPx shouldBe 110f
            it.relaxed shouldBe false
            it.fits shouldBe true
        }
        // se saldría por la derecha: se desplaza lo justo y se marca
        AnchorPlacement.place(20f, 300f, 150f, 16f, 384f).let {
            it.offsetPx shouldBe 84f
            it.relaxed shouldBe true
        }
        // más ancha que la pantalla: no cabe, hay que partirla
        AnchorPlacement.place(100f, 500f, 150f, 16f, 384f).fits shouldBe false
    }

    "el reparto A/B es el mismo para siempre: generador propio con vector fijo, no el de Kotlin" {
        val config = OrpConfig(enabled = true, strategyId = OrpStrategyId.AB, abSeed = 42L)
        val resolver = OrpResolver(config, sentenceCount = 8)
        (0 until 8).map { resolver.arm(it) } shouldBe listOf(1, 0, 0, 1, 0, 1, 0, 1)
        val random = SplitMix64Random(42L)
        List(3) { random.nextBits(32).toUInt().toLong() } shouldBe listOf(3184996902L, 686809907L, 1196582743L)
        SplitMix64Random(42L).nextBits(0) shouldBe 0
    }
})
