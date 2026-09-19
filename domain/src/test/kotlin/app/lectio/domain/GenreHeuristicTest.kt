package app.lectio.domain

import app.lectio.core.model.TextGenre
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.PropTestConfig
import io.kotest.property.checkAll

class GenreHeuristicTest : StringSpec({
    val tokenizer = Tokenizer(SpanishProfile())

    fun suggest(
        text: String,
        config: GenreHeuristicConfig = GenreHeuristicConfig(),
    ): TextGenre {
        val tokens = tokenizer.tokenize(text)
        return GenreHeuristic.suggest(text, tokens, TextMetrics.of(text, tokens), config)
    }

    val legal = "Artículo 1. Objeto y ámbito de aplicación.\n" +
        "La presente ley tiene por objeto regular el régimen jurídico de las disposiciones generales. " +
        "Lo dispuesto en el apartado segundo se aplicará conforme al reglamento que la desarrolle.\n" +
        "Artículo 2. Derogación normativa.\n" +
        "Quedan derogadas cuantas disposiciones de igual o inferior rango se opongan a lo establecido en " +
        "esta ley, en particular el decreto citado en el artículo anterior y la resolución del tribunal."

    val academic = "Como señala García (2004), la memoria de trabajo limita la comprensión lectora. Otros " +
        "autores sostienen una postura distinta (Martínez, 1998; Núñez, 2010). La discusión sobre el papel " +
        "de la atención sigue abierta en la literatura reciente (Olaizola et al., 2015). En este capítulo se " +
        "revisan las principales propuestas teóricas y se discuten sus implicaciones para la enseñanza."

    val scientific = "Los ratones recibieron una dosis de 25 mg por kilo durante catorce días (García et al., " +
        "2019). La temperatura se mantuvo a 37 °C y la humedad relativa en el 60 %. Tras el tratamiento, la " +
        "concentración plasmática descendió un 35 % respecto al grupo de control (Núñez, 2021). Las muestras " +
        "se centrifugaron a 3.000 g durante 10 min."

    val simpleStory = "—Hola, Ana —dijo Luis.\n—Hola. ¿Vamos al río?\n—Sí. Hace sol.\n" +
        "Los dos fueron al río. El agua era fría. Ana rió mucho.\n—Mira, un pez —dijo Luis.\n—Es muy bonito."

    val literary = "—Desesperadamente contemplaba la inmensidad crepuscular —murmuró Aureliano.\n" +
        "—Nunca comprenderás la melancolía indescriptible de aquellas tardes interminables.\n" +
        "La habitación permanecía silenciosa, envuelta en una penumbra misteriosa y persistente.\n" +
        "—Recuerdo perfectamente la desolación inexplicable del cementerio abandonado."

    val popular = "El cerebro humano pesa algo más de un kilo. Tiene miles de millones de neuronas. Cada " +
        "neurona se une con otras muchas. Así se forman redes que guardan lo que aprendemos. Cuando leemos, " +
        "varias zonas del cerebro trabajan a la vez. Unas ven las letras y otras buscan el sentido de las " +
        "palabras. Por eso leer es un ejercicio muy completo."

    val essay = "La consideración epistemológica de la fenomenología hermenéutica contemporánea exige, aunque " +
        "resulte paradójico, una reconstrucción metodológica de la intencionalidad mediante categorías " +
        "conceptuales cuya justificación permanece indeterminada, de modo que cualquier aproximación " +
        "interpretativa presupone necesariamente una determinada comprensión ontológica de la historicidad."

    "cada regla con un texto que la cumple claramente (docs/05 §6)" {
        listOf(
            legal to TextGenre.JURIDICO,
            academic to TextGenre.ACADEMICO,
            scientific to TextGenre.CIENTIFICO,
            simpleStory to TextGenre.NARRATIVA_SENCILLA,
            literary to TextGenre.LITERATURA,
            popular to TextGenre.DIVULGACION,
            essay to TextGenre.ENSAYO,
        ).forAll { (text, genre) -> suggest(text) shouldBe genre }
    }

    "sin palabras no hay indicio: DIVULGACION" {
        suggest("") shouldBe TextGenre.DIVULGACION
        suggest("* * *") shouldBe TextGenre.DIVULGACION
    }

    "una ley mencionada de paso no hace jurídica una noticia" {
        val news = "El Gobierno aprobó ayer una ley sobre la vivienda. La norma llega tras meses de negociación " +
            "con los grupos y las comunidades. Los inquilinos podrán pedir una rebaja del alquiler si su casa " +
            "no cumple las condiciones mínimas, y los propietarios tendrán ayudas para reformarla."
        suggest(news) shouldNotBe TextGenre.JURIDICO
    }

    "un año suelto en un texto de historia no lo hace académico" {
        val history = "Colón llegó a América en 1492, tras un viaje largo y difícil. Los barcos eran pequeños " +
            "y la comida escaseaba. Muchos marineros tenían miedo, porque nadie sabía qué había al otro lado " +
            "del mar. Cuando por fin vieron tierra, la alegría fue enorme. Aquella isla cambió la historia de " +
            "dos continentes, aunque ellos todavía no lo sabían."
        suggest(history) shouldNotBe TextGenre.ACADEMICO
        suggest(history) shouldNotBe TextGenre.CIENTIFICO
    }

    "el jurídico va antes que el académico: un texto legal también cita con cifras" {
        suggest("$legal Véase la resolución de 12 de marzo (BOE, 2019) y la sentencia (TS, 2020).") shouldBe
            TextGenre.JURIDICO
    }

    "los umbrales son configurables" {
        val strict = GenreHeuristicConfig(legalPerThousand = 1_000.0)
        suggest(legal, strict) shouldNotBe TextGenre.JURIDICO
        val lenient = GenreHeuristicConfig(easyExpositoryInflesz = -1_000.0)
        suggest(essay, lenient) shouldBe TextGenre.DIVULGACION
    }

    "siempre propone uno de los géneros que sabe distinguir (propiedad)" {
        val proposable = setOf(
            TextGenre.JURIDICO,
            TextGenre.ACADEMICO,
            TextGenre.CIENTIFICO,
            TextGenre.NARRATIVA_SENCILLA,
            TextGenre.LITERATURA,
            TextGenre.DIVULGACION,
            TextGenre.ENSAYO,
        )
        checkAll(PropTestConfig(iterations = 100), SpanishText.text(minWords = 20, maxWords = 400)) { text ->
            (suggest(text) in proposable) shouldBe true
        }
    }
})
