package app.lectio.tools.corpus

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.checkAll

/**
 * Cómo se comparan dos trozos de español. Es la pieza de la que cuelgan cuatro reglas, así que sus
 * decisiones —qué es la misma palabra, qué palabra no cuenta— se fijan aquí.
 */
class NormalizeTest : StringSpec({

    val prefix = Thresholds().stemPrefixMatch

    "las tildes se van y la eñe se queda" {
        // Fundir la eñe juntaría «año» con «ano», que no es un detalle tipográfico.
        Normalize.canonical("ácido") shouldBe Normalize.canonical("acido")
        Normalize.canonical("año") shouldNotBe Normalize.canonical("ano")
    }

    "los signos se vuelven espacio: una cita literal lo es aunque lleve raya de diálogo" {
        Normalize.canonical("—Sale despacio, y las láminas se apilan.") shouldBe
            "sale despacio y las laminas se apilan"
    }

    "el emparejado por raíz junta el plural y pierde la conjugación" {
        withClue("es un sucedáneo de lematización, y se dice cuál es el precio") {
            Normalize.matches("láminas", "lámina", prefix) shouldBe true
            Normalize.matches("agua", "aguantan", prefix) shouldBe false
            Normalize.matches("abre", "abren", prefix) shouldBe false
        }
    }

    "el solape es contención, no Jaccard" {
        // Da 1,00 cuando una respuesta está dentro de otra, que es justo lo que interesa ver.
        val corta = Normalize.content("las láminas quedan encajadas")
        val larga = Normalize.content("sale despacio y las láminas se apilan y quedan encajadas")

        val (ratio, shared) = Normalize.overlap(corta, larga, prefix)
        ratio shouldBe 1.0
        shared shouldBe 3
    }

    "el par del piloto: se parecen sin ser uno subcadena del otro" {
        // Es la prueba de que la regla que pedía `validacion.md` —«ninguna correcta es subcadena de
        // otra»— no habría cazado su propio hallazgo: aquí no hay subcadena y sí hay eco.
        val b1 = Normalize.content("Sale despacio, y las láminas se apilan y quedan encajadas")
        val b4 = Normalize.content("Porque las láminas quedan encajadas y ya no recuperan el hueco")

        val (ratio, shared) = Normalize.overlap(b1, b4, prefix)
        (ratio >= Thresholds().echoOverlap) shouldBe true
        (shared >= Thresholds().echoRoots) shouldBe true
    }

    "la lista de paro está congelada" {
        // Mover una entrada cambia si ECHO dispara. Si este test se pone rojo, hay que volver a
        // medir el piloto antes de dar por bueno el cambio, no actualizar el número.
        // El número no es un objetivo: es el tamaño que tenía la lista cuando se midió el piloto.
        Normalize.STOP_WORDS.size shouldBe 101
        listOf("que", "porque", "este", "todo").forEach { (it in Normalize.STOP_WORDS) shouldBe true }
        listOf("agua", "sal", "láminas").forEach { (it in Normalize.STOP_WORDS) shouldBe false }
    }

    "ni Normalize ni TextAnalysis se rompen con prosa española arbitraria" {
        val measure = Measure()
        checkAll(SpanishText.text(minWords = 20, maxWords = 200)) { text ->
            val analysis = TextAnalysis(text, measure.of(text))
            Normalize.content(text)
            analysis.singleLineBreaks()
            if (text.isNotEmpty()) {
                analysis.paragraphOf(0)
                analysis.splitsWord(0)
            }
        }
    }
})
