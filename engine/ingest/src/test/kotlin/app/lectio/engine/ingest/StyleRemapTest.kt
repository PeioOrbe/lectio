package app.lectio.engine.ingest

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * Recolocar los estilos cuando la revisión edita el cuerpo (G599): por párrafos, los de uno intacto se
 * desplazan y los de uno cambiado se pierden y se cuentan.
 */
class StyleRemapTest : StringSpec({
    val config = PropTestConfig(iterations = 300)

    "con el mismo cuerpo no se pierde nada (propiedad)" {
        checkAll(config, samples) { sample ->
            val body = sample.body
            StyleRemap.remap(sample.styles, body, String(body.toCharArray())) shouldBe RemapResult(sample.styles, 0)
            // un párrafo añadido al final no mueve nada de lo de antes, salvo lo que estaba al final
            val after = body + "\nUn párrafo añadido."
            val result = StyleRemap.remap(sample.styles, body, after)
            result.lostSpans shouldBe 0
            result.styles.spans shouldContainExactly sample.styles.spans
            result.styles.headings shouldContainExactly sample.styles.headings.map {
                if (it.bodyOffset == body.length) it.copy(bodyOffset = after.length) else it
            }
        }
    }

    "editar un párrafo pierde solo sus tramos y los cuenta; los demás se desplazan (propiedad)" {
        checkAll(config, samples, Arb.int(0..1_000)) { sample, pick ->
            val k = pick % sample.paragraphs.size
            val edited = sample.paragraphs.toMutableList().also { it[k] = "Reescrito por el usuario: " + it[k] }
            val expectation = Expectation(sample, edited, newIndexOf = { j -> j.takeIf { it != k } })
            expectation.check(StyleRemap.remap(sample.styles, sample.body, edited.joinToString("\n")))
        }
    }

    "insertar un párrafo desplaza lo de detrás y no pierde nada (propiedad)" {
        checkAll(config, samples, Arb.int(0..1_000)) { sample, pick ->
            val k = pick % (sample.paragraphs.size + 1)
            val inserted = sample.paragraphs.toMutableList().also { it.add(k, "Un párrafo nuevo, en medio.") }
            val expectation = Expectation(sample, inserted, newIndexOf = { j -> if (j < k) j else j + 1 })
            val result = StyleRemap.remap(sample.styles, sample.body, inserted.joinToString("\n"))
            expectation.check(result)
            result.lostSpans shouldBe 0
        }
    }

    "quitar un párrafo pierde sus tramos y sus títulos y desplaza lo de detrás (propiedad)" {
        checkAll(config, samples, Arb.int(0..1_000)) { sample, pick ->
            val k = pick % sample.paragraphs.size
            val removed = sample.paragraphs.toMutableList().also { it.removeAt(k) }
            val expectation = Expectation(
                sample,
                removed,
                newIndexOf = { j ->
                    when {
                        j < k -> j
                        j > k -> j - 1
                        else -> null
                    }
                },
            )
            expectation.check(StyleRemap.remap(sample.styles, sample.body, removed.joinToString("\n")))
        }
    }

    "los títulos y los cambios de escena siguen a su párrafo; el de un párrafo cambiado se pierde" {
        val before = "Uno.\nDos.\nTres."
        val styles = TextStyles(
            spans = listOf(StyleSpan(StyleKind.SCENE_BREAK, 5, 5), StyleSpan(StyleKind.SCENE_BREAK, 10, 10)),
            headings = listOf(StyledHeading("Capítulo", 1, 5), StyledHeading("Otro", 1, 10)),
        )
        val after = "Cero.\nUno.\nDos.\nTres, corregido."
        val result = StyleRemap.remap(styles, before, after)
        result.styles shouldBe TextStyles(
            spans = listOf(StyleSpan(StyleKind.SCENE_BREAK, 11, 11)),
            headings = listOf(StyledHeading("Capítulo", 1, 11)),
        )
        // el título perdido no cuenta: tras editar, los títulos que valen son los del editor
        result.lostSpans shouldBe 1
    }

    "una cita de varios párrafos se queda si todos siguen intactos y seguidos, y si no se pierde" {
        val before = "Antes.\nCita uno.\nCita dos.\nDespués."
        val quote = StyleSpan(StyleKind.QUOTE, 7, 26)
        val styles = TextStyles(listOf(quote), emptyList())
        before.substring(quote.start, quote.end) shouldBe "Cita uno.\nCita dos."

        val moved = StyleRemap.remap(styles, before, "Un preámbulo.\n$before")
        moved.styles.spans shouldContainExactly listOf(StyleSpan(StyleKind.QUOTE, 21, 40))
        moved.lostSpans shouldBe 0

        val split = StyleRemap.remap(styles, before, "Antes.\nCita uno.\nEn medio.\nCita dos.\nDespués.")
        split.styles.spans shouldContainExactly emptyList()
        split.lostSpans shouldBe 1
    }

    "lo que estaba al final sigue al final; un tramo fuera del cuerpo viejo se pierde y se cuenta" {
        val before = "Uno.\nDos."
        val styles = TextStyles(
            spans = listOf(StyleSpan(StyleKind.ITALIC, 5, 8), StyleSpan(StyleKind.ITALIC, 7, 30)),
            headings = listOf(StyledHeading("Apéndice", 1, before.length)),
        )
        val result = StyleRemap.remap(styles, before, "Uno.\nDos.\nTres.")
        result.styles shouldBe TextStyles(
            spans = listOf(StyleSpan(StyleKind.ITALIC, 5, 8)),
            headings = listOf(StyledHeading("Apéndice", 1, "Uno.\nDos.\nTres.".length)),
        )
        result.lostSpans shouldBe 1
    }

    "con párrafos repetidos, cada tramo va con el suyo" {
        val before = "Sí.\nNo.\nSí."
        val styles = TextStyles(listOf(StyleSpan(StyleKind.ITALIC, 8, 10)), emptyList()) // el segundo «Sí»
        val result = StyleRemap.remap(styles, before, "Sí.\nTal vez.\nSí.")
        result.styles.spans shouldContainExactly listOf(StyleSpan(StyleKind.ITALIC, 13, 15))
        result.lostSpans shouldBe 0
    }

    "si lo de en medio es demasiado grande no se empareja: se pierde, se dice aparte y lo de los extremos se queda" {
        val before = "A.\nB.\nC.\nD."
        val styles = TextStyles(
            spans = listOf(0, 3, 6, 9).map { StyleSpan(StyleKind.BOLD, it, it + 1) },
            headings = emptyList(),
        )
        // en medio quedan «B.\nC.» frente a «C.\nB.»: con sitio, la subsecuencia salva uno de los dos
        val after = "A.\nC.\nB.\nD."
        StyleRemap.remap(styles, before, after).also {
            it.lostSpans shouldBe 1
            it.lostByCap shouldBe 0
        }
        val capped = StyleRemap.remap(styles, before, after, maxCells = 4)
        capped.styles.spans shouldContainExactly
            listOf(StyleSpan(StyleKind.BOLD, 0, 1), StyleSpan(StyleKind.BOLD, 9, 10))
        // «B.» y «C.» siguen en el cuerpo nuevo, tal cual: se perdieron por el tope, no por la edición (B21, B27)
        capped.lostSpans shouldBe 0
        capped.lostByCap shouldBe 2
    }

    "con el tope, lo de un párrafo que ya no está es de la edición, y lo de uno que sigue, del tope" {
        val before = "A.\nB.\nC.\nD.\nE."
        val styles = TextStyles(
            spans = listOf(0, 3, 6, 9, 12).map { StyleSpan(StyleKind.ITALIC, it, it + 1) },
            headings = emptyList(),
        )
        // «D.» se quita y entra «X.»; «B.» y «C.» cambian de sitio sin cambiar de texto
        val after = "A.\nC.\nX.\nB.\nE."
        val capped = StyleRemap.remap(styles, before, after, maxCells = 4)
        capped.styles.spans shouldContainExactly
            listOf(StyleSpan(StyleKind.ITALIC, 0, 1), StyleSpan(StyleKind.ITALIC, 12, 13))
        capped.lostSpans shouldBe 1
        capped.lostByCap shouldBe 2
        // con sitio, la subsecuencia salva uno de los dos y todo lo perdido es de la edición
        StyleRemap.remap(styles, before, after).also {
            it.lostSpans shouldBe 2
            it.lostByCap shouldBe 0
        }
    }

    "un tramo entre un párrafo emparejado y otro que se quedó sin mirar se pierde por el tope" {
        val before = "A.\nB.\nC."
        val quote = StyleSpan(StyleKind.QUOTE, 0, 5) // «A.» y «B.», dos párrafos
        val styles = TextStyles(listOf(quote), emptyList())
        val capped = StyleRemap.remap(styles, before, "A.\nX.\nB.\nY.", maxCells = 1)
        capped.styles.spans shouldContainExactly emptyList()
        capped.lostSpans shouldBe 0
        capped.lostByCap shouldBe 1
        // si uno de sus párrafos ya no está, es de la edición aunque el otro se quedara sin mirar
        val edited = StyleRemap.remap(styles, before, "A.\nX.\nB, cambiado.\nY.", maxCells = 1)
        edited.lostSpans shouldBe 1
        edited.lostByCap shouldBe 0
    }

    "con el tope a cero, editar un párrafo sigue siendo de la edición: nada se achaca al tope (propiedad)" {
        checkAll(config, samples, Arb.int(0..1_000)) { sample, pick ->
            val k = pick % sample.paragraphs.size
            val edited = sample.paragraphs.toMutableList().also { it[k] = "Reescrito por el usuario: " + it[k] }
            val result = StyleRemap.remap(sample.styles, sample.body, edited.joinToString("\n"), maxCells = 0)
            Expectation(sample, edited, newIndexOf = { j -> j.takeIf { it != k } }).check(result)
        }
    }

    "con el tope a cero, dos párrafos que cambian de sitio pierden lo de en medio por el tope (propiedad)" {
        checkAll(config, samples, Arb.int(0..1_000), Arb.int(0..1_000)) { sample, pickA, pickB ->
            val size = sample.paragraphs.size
            val i = minOf(pickA % size, pickB % size)
            val j = maxOf(pickA % size, pickB % size)
            if (i < j) {
                val swapped = sample.paragraphs.toMutableList().also {
                    it[i] = sample.paragraphs[j]
                    it[j] = sample.paragraphs[i]
                }
                val after = swapped.joinToString("\n")
                val starts = startsOf(sample.paragraphs)
                val end = starts[j] + sample.paragraphs[j].length
                // los tramos de los párrafos i..j: los de un párrafo empiezan en él (Sample)
                val inMiddle = sample.styles.spans.count { it.start >= starts[i] && it.start <= end }

                val capped = StyleRemap.remap(sample.styles, sample.body, after, maxCells = 0)
                capped.lostSpans shouldBe 0
                capped.lostByCap shouldBe inMiddle
                capped.styles.spans.size shouldBe sample.styles.spans.size - inMiddle
                // sin el tope, lo que se pierde es de la edición, que es lo que hizo el cambio de sitio
                StyleRemap.remap(sample.styles, sample.body, after).lostByCap shouldBe 0
            }
        }
    }

    "de un cuerpo vacío a otro, lo que había en el cero sigue al final" {
        val styles = TextStyles(emptyList(), listOf(StyledHeading("Solo título", 1, 0)))
        StyleRemap.remap(styles, "", "Texto nuevo.").styles.headings shouldContainExactly
            listOf(StyledHeading("Solo título", 1, "Texto nuevo.".length))
    }
})

/** Un cuerpo de párrafos distintos con sus estilos, todos dentro de un párrafo o al final. */
private class Sample(
    val paragraphs: List<String>,
    val styles: TextStyles,
) {
    val body: String = paragraphs.joinToString("\n")

    override fun toString(): String = "Sample(paragraphs=$paragraphs, styles=$styles)"
}

/** Dónde empieza cada párrafo de [paragraphs] en su cuerpo. */
private fun startsOf(paragraphs: List<String>): List<Int> =
    paragraphs.runningFold(0) { acc, p -> acc + p.length + 1 }.dropLast(1)

/**
 * Lo que tiene que salir al pasar los estilos de [sample] a [changed]: [newIndexOf] dice adónde fue cada
 * párrafo viejo, o null si cambió o se quitó. Lo de un párrafo que sigue va al mismo sitio dentro de él; lo
 * del final, al final; lo demás se pierde, y los tramos perdidos se cuentan.
 */
private class Expectation(
    private val sample: Sample,
    private val changed: List<String>,
    private val newIndexOf: (Int) -> Int?,
) {
    private val oldStarts = startsOf(sample.paragraphs)
    private val newStarts = startsOf(changed)
    private val oldLength = sample.body.length
    private val newLength = changed.joinToString("\n").length

    fun check(result: RemapResult) {
        val spans = sample.styles.spans.mapNotNull { span ->
            moved(span.start)?.let { span.copy(start = it, end = it + span.end - span.start) }
        }
        val headings = sample.styles.headings.mapNotNull { h -> moved(h.bodyOffset)?.let { h.copy(bodyOffset = it) } }
        result.styles.spans shouldContainExactly spans
        result.styles.headings shouldContainExactly headings
        result.lostSpans shouldBe sample.styles.spans.size - spans.size
        result.lostByCap shouldBe 0
        // y cada tramo que se queda dice lo mismo que decía
        val newBody = changed.joinToString("\n")
        sample.styles.spans.filter { moved(it.start) != null }.zip(result.styles.spans).forEach { (old, new) ->
            newBody.substring(new.start, new.end) shouldBe sample.body.substring(old.start, old.end)
        }
    }

    private fun moved(offset: Int): Int? {
        if (offset == oldLength) return newLength
        val j = oldStarts.indexOfLast { it <= offset }
        return newIndexOf(j)?.let { newStarts[it] + offset - oldStarts[j] }
    }
}

/**
 * De uno a doce párrafos de prosa, distintos entre sí, con cursivas y negritas dentro de un párrafo, citas
 * de párrafos enteros, cambios de escena al principio de un párrafo y títulos al principio de uno o al
 * final del cuerpo.
 */
private val samples: Arb<Sample> = arbitrary { rs ->
    val r = rs.random
    val paragraphs = List(r.nextInt(1, 13)) { k ->
        List(r.nextInt(1, 12)) { SpanishText.words.random(r) }.joinToString(" ") + " ($k)."
    }
    val starts = startsOf(paragraphs)
    val spans = ArrayList<StyleSpan>()
    val headings = ArrayList<StyledHeading>()
    paragraphs.forEachIndexed { k, p ->
        val at = starts[k]
        if (r.nextInt(5) == 0) headings += StyledHeading("Título $k", 1 + r.nextInt(3), at)
        if (r.nextInt(5) == 0) spans += StyleSpan(StyleKind.SCENE_BREAK, at, at)
        if (r.nextInt(5) == 0) spans += StyleSpan(StyleKind.QUOTE, at, at + p.length)
        repeat(r.nextInt(0, 3)) { spans += inside(r, at, p.length) }
    }
    val body = paragraphs.joinToString("\n")
    if (r.nextInt(4) == 0) headings += StyledHeading("Apéndice", 1, body.length)
    Sample(paragraphs, TextStyles(spans, headings))
}

/** Una cursiva o una negrita no vacía dentro del párrafo que empieza en [at] y mide [length]. */
private fun inside(
    r: Random,
    at: Int,
    length: Int,
): StyleSpan {
    val start = r.nextInt(length)
    val end = r.nextInt(start + 1, length + 1)
    return StyleSpan(if (r.nextBoolean()) StyleKind.ITALIC else StyleKind.BOLD, at + start, at + end)
}
