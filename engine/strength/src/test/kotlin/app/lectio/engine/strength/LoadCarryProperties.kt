package app.lectio.engine.strength

import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthLimits
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.config
import app.lectio.engine.strength.StrengthFixtures.rep
import app.lectio.engine.strength.StrengthFixtures.set
import app.lectio.engine.strength.StrengthFixtures.thickness
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * «Los mismos discos» como propiedades (capa C2a): el camino de una lectura hacia atrás por sus `previous` vale el
 * producto de sus pasos hasta la primera lectura de antes del límite, y nada si se corta —un `previous` nulo o una
 * lectura que no está—; un 0,40 en el camino lo deja por debajo de cualquier umbral posible; y una serie de barra se
 * arrastra si y solo si ese camino llega, con un producto en el umbral.
 *
 * El oráculo no recorre los `previous`: sale de cómo se generó la cadena, paso a paso por su índice.
 */
class LoadCarryProperties : StringSpec({
    "el camino vale el producto de sus pasos hasta antes del límite, y nada si se corta" {
        checkAll(chains) { chain ->
            withClue(chain) {
                LoadCarry.chainConfidence(chain.last, chain.present, chain.before) shouldBe chain.expected
            }
        }
    }

    "un 0,40 en el camino lo deja por debajo de cualquier umbral que deje Ajustes" {
        var cut = 0
        checkAll(chains) { chain ->
            val result = LoadCarry.chainConfidence(chain.last, chain.present, chain.before)
            if (result != null && chain.walked.any { chain.links[it] == TOUCH }) {
                cut++
                result shouldBeLessThan StrengthLimits.DOUBT_THRESHOLD.start
            }
        }
        withClue("y se probó alguna vez") { cut shouldBeGreaterThan 0 }
    }

    "una serie de barra se arrastra si y solo si el camino llega antes de su anterior con el producto en el umbral" {
        val threshold = 0.95
        var carried = 0
        checkAll(chains) { chain ->
            // La anterior, de barra y con 80 kg que confirmó el usuario —su carga vale 1—, empieza en el límite; la
            // serie, después de la última lectura, que es dudosa y propone esos mismos 80 kg: la puerta pasa, y lo
            // único que decide es el camino.
            val previous = set(
                0,
                loadKg = 80.0,
                loadOrigin = LoadOrigin.CONFIRMED,
                startMicros = chain.before,
                endMicros = chain.before,
            )
            val start = chain.last.atMicros + SECOND
            val judged = SetJudge.judge(
                id = "s1-1",
                sessionId = "s1",
                orderIndex = 1,
                reps = listOf(rep(start)),
                previousSets = listOf(previous),
                readings = chain.present,
                config = config(loadThreshold = threshold),
            )
            val expected = chain.expected
            val carries = expected != null && expected >= threshold && chain.last.atMicros >= chain.before
            if (carries) carried++
            withClue(chain) {
                (judged.set.loadOrigin == LoadOrigin.CARRIED) shouldBe carries
                if (carries) judged.set.loadConfidence.shouldNotBeNull() shouldBe expected
            }
        }
        withClue("y se arrastró alguna vez") { carried shouldBeGreaterThan 0 }
    }
})

/** El «sin cambios» de un toque (§4.7 del contrato): por debajo del mínimo del rango del umbral. */
private const val TOUCH = 0.40

/**
 * Una cadena de lecturas, la `k`-ésima a los `10·(k+1)` s, cada una con su `previous` a la anterior con la confianza
 * [links]`[k]` —null: no comparó—; las de [broken] apuntan a un instante sin lectura; las de [missing] no están en
 * la lista que se pasa. Se mira desde la última, hasta [before].
 */
private data class Chain(
    val links: List<Double?>,
    val broken: Set<Int>,
    val missing: Set<Int>,
    val before: Long,
) {
    val readings: List<LoadReading> = links.indices.map { k ->
        val at = (k + 1) * 10 * SECOND
        val link = links[k]
        val previousAt = if (k in broken) at - 5 * SECOND else k * 10 * SECOND
        thickness(
            side = listOf(20.0, 10.0),
            atMicros = at,
            confidence = 0.5,
            previous = if (k == 0 || link == null) null else PreviousReading(previousAt, link),
        )
    }

    val last: LoadReading
        get() = readings.last()

    /** La lista que se pasa: sin las de [missing], nunca la última, que es de la que se parte. */
    val present: List<LoadReading>
        get() = readings.filterIndexed { k, _ -> k !in missing || k == links.lastIndex }

    /** Los índices de los pasos que da el camino, de la última hacia atrás, mientras siga después del límite. */
    val walked: List<Int>
        get() = links.indices.reversed().takeWhile { k -> readings[k].atMicros > before }

    /** El producto, contado por los índices y no por los `previous`; null si se corta antes de llegar. */
    val expected: Double?
        get() {
            var product = 1.0
            for (k in walked) {
                val link = links[k]
                val cut = k == 0 || link == null || k in broken || (k - 1) in missing
                if (cut) return null
                product *= checkNotNull(link)
            }
            return product
        }
}

private val chains = arbitrary { rs ->
    val size = rs.random.nextInt(1, 7)
    Chain(
        links = List(size) { listOf(1.0, 0.9999, 0.99, 0.95, TOUCH, 0.02, null).random(rs.random) },
        broken = (1 until size).filter { rs.random.nextInt(8) == 0 }.toSet(),
        missing = (0 until size - 1).filter { rs.random.nextInt(8) == 0 }.toSet(),
        before = rs.random.nextLong(0, (size + 1) * 10L) * SECOND,
    )
}
