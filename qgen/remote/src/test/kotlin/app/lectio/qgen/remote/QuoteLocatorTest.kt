package app.lectio.qgen.remote

import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.text.Normalizer

/**
 * La cita del modelo convertida en evidencia (docs/06 §2.2, D17 del contrato de la fase 9). Lo que se
 * vigila es que la evidencia señale **el pasaje que el modelo citó**, contado sobre el cuerpo del trozo tal
 * como llegó —sin `trim`—, aunque el modelo haya cambiado las comillas, los blancos o una mayúscula.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija la semilla y las iteraciones
class QuoteLocatorTest : StringSpec({

    "una cita exacta da el tramo exacto" {
        val quote = "Los granos se reordenan, se acomodan en posiciones más apretadas"

        QuoteLocator.locate(BODY, quote) shouldBe Evidence(BODY.indexOf(quote), BODY.indexOf(quote) + quote.length)
    }

    "los saltos de línea y los espacios de más no importan, y el tramo abarca el salto del original" {
        // En el cuerpo, «baja.» y «Los granos» están separados por un salto de línea.
        val quote = "la presión del agua entre los granos baja. Los granos se reordenan"

        val evidence = QuoteLocator.locate(BODY, quote).shouldNotBeNull()

        evidence.start shouldBe BODY.indexOf("la presión del agua")
        evidence.end shouldBe BODY.indexOf("Los granos se reordenan") + "Los granos se reordenan".length
        withClue("dos espacios donde el cuerpo tiene uno") {
            QuoteLocator.locate(BODY, "sus láminas  quedan   encajadas en una ordenación").shouldNotBeNull()
        }
    }

    "una mayúscula inicial cambiada se encuentra, y los offsets son sobre el cuerpo SIN trim" {
        // El cuerpo empieza por "\n\n": recortarlo desplazaría todos los offsets dos posiciones.
        BODY.startsWith("\n\n") shouldBe true

        val evidence = QuoteLocator.locate(BODY, "cuando se bombea un acuífero más deprisa").shouldNotBeNull()

        evidence.start shouldBe 2
        BODY.substring(evidence.start, evidence.end) shouldBe "Cuando se bombea un acuífero más deprisa"
    }

    "comillas rectas contra comillas latinas, y guion contra raya" {
        val evidence = QuoteLocator.locate(BODY, "Eso lo sabe \"cualquier\" pocero -dijo Andrés").shouldNotBeNull()

        BODY.substring(evidence.start, evidence.end) shouldBe "Eso lo sabe «cualquier» pocero —dijo Andrés"
    }

    "comillas y puntuación en los extremos de la cita se ignoran" {
        val evidence = QuoteLocator.locate(BODY, "«En las arenas el descenso se recupera en parte.»").shouldNotBeNull()

        BODY.substring(evidence.start, evidence.end) shouldBe "En las arenas el descenso se recupera en parte"
    }

    "una cita con puntos suspensivos da el tramo del principio del primer trozo al final del último" {
        val first = "En las arenas el descenso se recupera"
        val last = "sus láminas quedan encajadas en una ordenación nueva"

        val evidence = QuoteLocator.locate(BODY, "$first... $last").shouldNotBeNull()

        evidence shouldBe Evidence(BODY.indexOf(first), BODY.indexOf(last) + last.length)
        withClue("con el carácter de los puntos suspensivos, igual") {
            QuoteLocator.locate(BODY, "$first … $last") shouldBe evidence
        }
    }

    "una cita partida se ancla en la última aparición del primer tramo antes del segundo (R5, hallazgo 17)" {
        val body = "$JUAN. $ELSEWHERE Años después, $JUAN, pero volvió para el entierro de su madre."

        val evidence = QuoteLocator.locate(body, "$JUAN... volvió para el entierro de su madre").shouldNotBeNull()

        withClue("la primera aparición es otra frase: con ella, la evidencia abarcaría todo lo de en medio") {
            evidence.start shouldBe body.lastIndexOf(JUAN)
        }
        body.substring(evidence.start, evidence.end) shouldBe "$JUAN, pero volvió para el entierro de su madre"
    }

    "con la primera aparición a más de 600 caracteres, la cita se encuentra igual, corta, en la última" {
        val far = List(8) { ELSEWHERE }.joinToString(" ")
        val body = "$JUAN. $far Años después, $JUAN, pero volvió para el entierro de su madre."
        (body.lastIndexOf(JUAN) - body.indexOf(JUAN)) shouldBeGreaterThan OllamaLimits.MAX_EVIDENCE_CHARS

        val evidence = QuoteLocator.locate(body, "$JUAN... volvió para el entierro de su madre").shouldNotBeNull()

        evidence.start shouldBe body.lastIndexOf(JUAN)
    }

    "con tres tramos, cada uno se ancla en su última aparición antes del siguiente" {
        val first = "el agua bajaba turbia por la acequia"
        val second = "los chopos de la orilla se doblaban"
        val third = "y el molinero cerró la compuerta"
        val body = "Aquel otoño $first y $second. $ELSEWHERE Otra tarde, $first, $second $third."

        val evidence = QuoteLocator.locate(body, "$first... $second... $third").shouldNotBeNull()

        body.substring(evidence.start, evidence.end) shouldBe "$first, $second $third"
    }

    "propiedad: con el primer tramo repetido, la evidencia va de su última aparición al final del segundo" {
        checkAll(
            PropTestConfig(seed = 20_260_930L, iterations = 200),
            Arb.list(Arb.list(Arb.element(WORDS), 0..40), 1..4),
            Arb.list(Arb.element(WORDS), 0..8),
            Arb.list(Arb.element(WORDS), 0..20),
        ) { leading, between, trailing ->
            val body = StringBuilder()
            var lastOpening = -1
            for (filler in leading) {
                body.append(filler.joinToString(" ")).append(' ')
                lastOpening = body.length
                body.append(OPENING).append(". ")
            }
            body.append(between.joinToString(" ")).append(' ')
            val closingAt = body.length
            body.append(CLOSING).append(' ').append(trailing.joinToString(" "))

            val evidence = QuoteLocator.locate(body.toString(), "$OPENING... $CLOSING")

            withClue("cuerpo «$body»") {
                evidence shouldBe Evidence(lastOpening, closingAt + CLOSING.length)
            }
        }
    }

    "un trozo de menos de 20 caracteres o trozos desordenados no se encuentran" {
        withClue("«Las arcillas, no» son 16 caracteres") {
            QuoteLocator.locate(BODY, "Las arcillas, no... que no se abre otra vez").shouldBeNull()
        }
        withClue("una cita entera de menos de 20 caracteres, tampoco") {
            QuoteLocator.locate(BODY, "el terreno pierde").shouldBeNull()
        }
        withClue("el segundo trozo está antes que el primero en el cuerpo") {
            val disordered = "sus láminas quedan encajadas... En las arenas el descenso se recupera"
            QuoteLocator.locate(BODY, disordered).shouldBeNull()
        }
    }

    "una cita que no está en el trozo no se encuentra" {
        QuoteLocator.locate(BODY, "Las arcillas se recuperan enteras en cuanto vuelve el agua").shouldBeNull()
        QuoteLocator.locate(BODY, "").shouldBeNull()
    }

    "un tramo de más de 600 caracteres no cuenta" {
        val opening = "Al principio del capítulo el agua sobraba en el valle"
        val closing = "y al final del capítulo el pozo estaba seco del todo"
        val filler = (1..40).joinToString(" ") { "relleno número de la línea" }
        val long = "$opening. $filler. $closing."
        val span = long.indexOf(closing) + closing.length - long.indexOf(opening)
        span shouldBeGreaterThan OllamaLimits.MAX_EVIDENCE_CHARS

        QuoteLocator.locate(long, "$opening... $closing").shouldBeNull()
        withClue("el mismo par, cerca, sí cuenta") {
            QuoteLocator.locate("$opening. Nada más. $closing.", "$opening... $closing").shouldNotBeNull()
        }
    }

    "una cita en NFD encuentra un cuerpo en NFC" {
        val nfc = "posiciones más apretadas y el terreno pierde altura"
        val nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD)
        nfd shouldNotBe nfc

        val evidence = QuoteLocator.locate(BODY, nfd).shouldNotBeNull()

        BODY.substring(evidence.start, evidence.end) shouldBe nfc
    }

    "propiedad: cualquier pasaje del cuerpo de 20 a 600 caracteres se encuentra, y el tramo es ese pasaje" {
        checkAll(
            PropTestConfig(seed = 20_260_930L, iterations = 300),
            Arb.list(Arb.element(WORDS), 40..160),
            Arb.list(Arb.element(SEPARATORS), 160..160),
            Arb.int(0..10_000),
            Arb.int(20..600),
        ) { words, separators, startSeed, length ->
            val body = "\n" + words.withIndex().joinToString("") { (i, word) -> word + separators[i] }
            val window = letterBoundedWindow(body, startSeed % body.length, length)
            if (window != null) {
                val evidence = QuoteLocator.locate(body, body.substring(window))
                withClue("pasaje «${body.substring(window)}»") {
                    val found = evidence.shouldNotBeNull()
                    folded(body.substring(found.start, found.end)) shouldBe folded(body.substring(window))
                    (found.end - found.start <= OllamaLimits.MAX_EVIDENCE_CHARS) shouldBe true
                }
            }
        }
    }
})

private const val BODY = "\n\nCuando se bombea un acuífero más deprisa de lo que la lluvia lo repone, " +
    "la presión del agua " +
    "entre los granos baja.\nLos granos se reordenan, se acomodan en posiciones más apretadas y el terreno " +
    "pierde altura. En las arenas el descenso se recupera en parte al volver el agua. Las arcillas, no: sus " +
    "láminas quedan encajadas en una ordenación nueva que no se abre otra vez. —Eso lo sabe «cualquier» " +
    "pocero —dijo Andrés."

/** Una frase que el texto repite, años después, con otra continuación. */
private const val JUAN = "Juan dijo que no volvería nunca a aquel pueblo"

/** Unos 300 caracteres de otra cosa, entre las dos veces que se dice la frase. */
private const val ELSEWHERE = "Pasaron once inviernos. El molino dejó de moler, la acequia se llenó de " +
    "juncos y nadie volvió a limpiarla; los chopos de la ribera crecieron torcidos hacia el agua. En la plaza " +
    "cerraron la fonda, luego la escuela, y el cartero dejó de subir los martes. Quedaron tres casas con humo " +
    "en la chimenea y un perro que ladraba a los coches."

/**
 * Los dos tramos de la propiedad: palabras que no están en [WORDS], así que ningún relleno los forma y cada
 * uno aparece solo donde se pone.
 */
private const val OPENING = "la piedra angular del viejo molino"
private const val CLOSING = "se hundió bajo el agua turbia del río"

/** Español con tildes, eñes, signos de apertura, comillas latinas y raya de diálogo. */
private val WORDS = listOf(
    "agua", "acuífero", "niño", "cigüeña", "¿Por", "qué?", "¡Ay!", "«dijo»", "—Ven", "presión",
    "Sabina", "el", "la", "de", "que", "pan", "mirlo", "3,5", "metros", "año", "después", "tapia",
    "Andrés", "arcilla", "según", "él", "había", "canción", "pequeño", "otoño",
)

private val SEPARATORS = listOf(" ", " ", " ", " ", " ", "\n", "\n\n", "  ", ", ", ". ")

/**
 * Un tramo de [body] desde [start] de unos [length] caracteres, recortado por dentro hasta empezar y
 * acabar en letra —lo que queda de una cita cuando se le quitan la puntuación y las comillas de los
 * extremos—, o null si, con los blancos colapsados, se queda en menos de 20.
 */
private fun letterBoundedWindow(
    body: String,
    start: Int,
    length: Int,
): IntRange? {
    var from = start
    var to = minOf(body.length, start + length) - 1
    while (from <= to && !body[from].isLetter()) from++
    while (to >= from && !body[to].isLetter()) to--
    // El mínimo es de la cita ya plegada: los blancos de más no cuentan.
    val window = from..to
    return window.takeIf { !it.isEmpty() && folded(body.substring(it)).length >= OllamaLimits.MIN_QUOTE_PIECE_CHARS }
}

/** El oráculo: blancos colapsados, minúsculas, y comillas y rayas iguales entre sí. */
private fun folded(text: String): String = text.lowercase()
    .replace(Regex("""\s+"""), " ")
    .map { c ->
        when (c) {
            '«', '»', '“', '”' -> '"'
            '—', '–' -> '-'
            else -> c
        }
    }.joinToString("")
