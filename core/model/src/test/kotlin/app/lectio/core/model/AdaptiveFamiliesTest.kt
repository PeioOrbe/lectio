package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * Las tablas de docs/10 §92b, valor a valor. Los dos mapas de abajo son la tabla entera: un modo o
 * un género nuevo que no esté en ellos rompe el test, además de no compilar el `when`, para que
 * nadie añada un valor sin decidir en qué bucket cae.
 */
class AdaptiveFamiliesTest : StringSpec({
    val modeFamilies = mapOf(
        ReadingMode.RSVP to ModeFamily.WORD_BY_WORD,
        ReadingMode.RSVP_ORP to ModeFamily.WORD_BY_WORD,
        ReadingMode.CHUNKED to ModeFamily.CHUNKED,
        ReadingMode.GUIDED_FIXATIONS to ModeFamily.PACED_PAGE,
        ReadingMode.CONVENTIONAL_PACED to ModeFamily.PACED_PAGE,
        ReadingMode.CONVENTIONAL to ModeFamily.FREE_PAGE,
        ReadingMode.SPEED_TEST to ModeFamily.FREE_PAGE,
        // sin bucket: no leen un texto con un ritmo propio, o son la sesión compuesta
        ReadingMode.PERIPHERAL_DRILL to null,
        ReadingMode.COMPREHENSION_TEST to null,
        ReadingMode.ADAPTIVE to null,
        ReadingMode.SKIMMING to null,
        // lee un texto, pero a gusto y fuera de la medida (fase 11, G576): no es una observación
        ReadingMode.COMFORT to null,
    )

    val genreFamilies = mapOf(
        TextGenre.NARRATIVA_SENCILLA to GenreFamily.NARRATIVE,
        TextGenre.LITERATURA to GenreFamily.NARRATIVE,
        TextGenre.DIVULGACION to GenreFamily.INFORMATIVE,
        TextGenre.NOTICIAS to GenreFamily.INFORMATIVE,
        TextGenre.ENSAYO to GenreFamily.ARGUMENTATIVE,
        TextGenre.FILOSOFIA to GenreFamily.ARGUMENTATIVE,
        TextGenre.ACADEMICO to GenreFamily.SPECIALIZED,
        TextGenre.TECNICO to GenreFamily.SPECIALIZED,
        TextGenre.CIENTIFICO to GenreFamily.SPECIALIZED,
        TextGenre.JURIDICO to GenreFamily.SPECIALIZED,
    )

    "cada modo está en la tabla y cae en su familia" {
        modeFamilies.keys shouldContainExactlyInAnyOrder ReadingMode.entries
        ReadingMode.entries.forEach { mode ->
            withClue(mode) { ModeFamily.of(mode) shouldBe modeFamilies.getValue(mode) }
        }
    }

    // La primera puerta de G578: sin familia no hay bucket, así que una lectura cómoda no puede mover la
    // curva aunque alguien la pasara por el adaptativo. Y va la última del enum: los nombres se guardan.
    "la lectura en páginas del lector cómodo no tiene familia y va al final del enum" {
        ModeFamily.of(ReadingMode.COMFORT).shouldBeNull()
        ReadingMode.entries.last() shouldBe ReadingMode.COMFORT
        ReadingMode.valueOf("COMFORT") shouldBe ReadingMode.COMFORT
    }

    "cada género está en la tabla y cae en su familia" {
        genreFamilies.keys shouldContainExactlyInAnyOrder TextGenre.entries
        TextGenre.entries.forEach { genre ->
            withClue(genre) { GenreFamily.of(genre) shouldBe genreFamilies.getValue(genre) }
        }
    }

    "las cuatro familias de cada lado se usan: 4 × 4 = 16 buckets" {
        modeFamilies.values.filterNotNull().toSet() shouldBe ModeFamily.entries.toSet()
        genreFamilies.values.toSet() shouldBe GenreFamily.entries.toSet()
    }

    "el papel guardado se lee por su nombre y el centinela de la v5 no es ningún papel" {
        SessionRole.entries.forEach { role -> SessionRole.of(role.name) shouldBe role }
        SessionRole.of(SessionRole.NOT_RECORDED).shouldBeNull()
        SessionRole.NOT_RECORDED shouldBe ImportProvenance.UNKNOWN
    }
})
