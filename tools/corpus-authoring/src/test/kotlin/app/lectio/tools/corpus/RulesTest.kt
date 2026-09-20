package app.lectio.tools.corpus

import app.lectio.core.model.QuestionType
import app.lectio.core.model.corpus.CorpusLicense
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * Una regla por caso, y **el vecino que no dispara**. Un test que solo comprueba que una regla salta
 * cuando tiene que saltar no dice nada sobre el ruido: lo que hace útil un umbral es que el caso
 * justo por debajo se quede callado.
 *
 * Todas las mutaciones parten del fixture limpio, que no dispara nada, así que lo que salta es
 * exactamente lo que cambió.
 */
class RulesTest : StringSpec({

    "OPTION_LENGTH: a cuatro caracteres de margen dispara, a tres no" {
        // Medido en el piloto: los 7 ítems con margen ≥ 4 tenían hallazgo; el siguiente valor era 3.
        // Las otras tres opciones miden 39, 39 y 36: la correcta tiene que llegar a 43 para sacarle
        // cuatro a la siguiente, y con 42 se queda en tres.
        fun conCorrectaDe(n: Int) = CorpusFixtures.mutate("A", 0) { q ->
            q.copy(options = q.options.mapIndexed { i, o -> if (i == 1) o.padEnd(n, '.') else o })
        }
        val tres = conCorrectaDe(42)
        val cuatro = conCorrectaDe(43)

        CorpusFixtures.problems(CorpusFixtures.report(tres)) shouldNotContain "OPTION_LENGTH@div-900-A-1"
        CorpusFixtures.problems(CorpusFixtures.report(cuatro)) shouldContain "OPTION_LENGTH@div-900-A-1"
    }

    "OPTION_LENGTH: la razón solo cuenta si la opción más larga pasa de 25 caracteres" {
        // nar-001-B-5 daba 1,54 con opciones de 12 a 20: ese es el falso positivo que el suelo quita.
        val cortas = CorpusFixtures.mutate("A", 4) { q ->
            q.copy(options = listOf("Casi un metro", "Dos dedos", "Tres palmos", "Medio brazo"), correctIndex = 1)
        }

        CorpusFixtures.problems(CorpusFixtures.report(cortas)) shouldNotContain "OPTION_LENGTH@div-900-A-5"
    }

    "OFFSET_COVERAGE: cero en un tipo explícito es error; en INFERENCE, solo se imprime" {
        val causal = CorpusFixtures.mutate("A", 3) { q ->
            q.copy(options = listOf("Porque un molino sube la mezcla", q.options[1], q.options[2], q.options[3]))
        }
        val inference = CorpusFixtures.mutate("A", 2) { q ->
            q.copy(options = listOf("Una vaca pinta en el prado alto", q.options[1], q.options[2], q.options[3]))
        }

        CorpusFixtures.problems(CorpusFixtures.report(causal)) shouldContain "OFFSET_COVERAGE@div-900-A-4"
        withClue("una inferencia buena no repite las palabras del texto: por eso queda exenta") {
            CorpusFixtures.problems(CorpusFixtures.report(inference)) shouldNotContain "OFFSET_COVERAGE@div-900-A-3"
        }
    }

    "OFFSET_FORM: un tramo que parte una palabra es error; incluir el signo de cierre, no" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val original = doc.questionSets[0].questions[0]
        val parte = CorpusFixtures.mutate("A", 0) { q -> q.copy(sourceCharStart = q.sourceCharStart!! + 2) }
        val sinPunto = CorpusFixtures.mutate("A", 0) { q -> q.copy(sourceCharEnd = q.sourceCharEnd!! - 1) }

        CorpusFixtures.problems(CorpusFixtures.report(parte)) shouldContain "OFFSET_FORM@div-900-A-1"
        withClue("los dos convenios de fin valen: con el signo de cierre dentro y fuera") {
            doc.text[original.sourceCharEnd!! - 1] shouldBe '.'
            CorpusFixtures.problems(CorpusFixtures.report(doc)) shouldNotContain "OFFSET_FORM@div-900-A-1"
            CorpusFixtures.problems(CorpusFixtures.report(sinPunto)) shouldNotContain "OFFSET_FORM@div-900-A-1"
        }
    }

    "OFFSET_FORM: a un tipo explícito no se le puede quitar el tramo" {
        val sinTramo = CorpusFixtures.mutate("A", 0) { q -> q.copy(sourceCharStart = null, sourceCharEnd = null) }
        val mainIdea = CorpusFixtures.doc(CorpusFixtures.CLEAN).questionSets[0].questions[1]

        CorpusFixtures.problems(CorpusFixtures.report(sinTramo)) shouldContain "OFFSET_FORM@div-900-A-1"
        withClue("MAIN_IDEA sí puede no citar: la idea central no está en ninguna frase suelta") {
            mainIdea.sourceCharStart shouldBe null
            CorpusFixtures.problems(CorpusFixtures.report(CorpusFixtures.doc(CorpusFixtures.CLEAN)))
                .shouldNotContain("OFFSET_FORM@div-900-A-2")
        }
    }

    "RANGE_OVERLAP: con una frase entera en medio se calla; sin ella, avisa" {
        // Es el criterio que sustituye a «quince palabras de separación»: con un número entrarían
        // pares que el informe humano no señala.
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val vecino = doc.questionSets[1].questions[4]
        val pegado = CorpusFixtures.mutate("B", 0) { q ->
            q.copy(sourceCharStart = vecino.sourceCharStart!! - 30, sourceCharEnd = vecino.sourceCharStart!! - 1)
        }

        CorpusFixtures.problems(CorpusFixtures.report(pegado)) shouldContain "RANGE_OVERLAP@div-900-B-1"
        CorpusFixtures.problems(CorpusFixtures.report(doc)) shouldNotContain "RANGE_OVERLAP@div-900-B-1"
    }

    "RANGE_OVERLAP: las cuatro maneras de citar lo mismo" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val vecino = doc.questionSets[1].questions[4]

        // Idéntico, contenido, pisándose y pegados: las cuatro ramas, porque el piloto solo
        // ejercita dos y sin esto se podrían borrar las otras sin que nada se pusiera rojo.
        val identico = CorpusFixtures.mutate("B", 0) { q ->
            q.copy(sourceCharStart = vecino.sourceCharStart, sourceCharEnd = vecino.sourceCharEnd)
        }
        val dentro = CorpusFixtures.mutate("B", 0) { q ->
            q.copy(sourceCharStart = vecino.sourceCharStart!! + 5, sourceCharEnd = vecino.sourceCharEnd!! - 5)
        }
        val pisando = CorpusFixtures.mutate("B", 0) { q ->
            q.copy(sourceCharStart = vecino.sourceCharStart!! - 20, sourceCharEnd = vecino.sourceCharStart!! + 20)
        }
        // Pegados: cero caracteres entre los dos tramos. Es el máximo de «miden lo mismo», y
        // `validacion.md` pedía literalmente que ningún rango «solape ni linde» con otro.
        val pegados = CorpusFixtures.mutate("B", 0) { q ->
            q.copy(sourceCharStart = vecino.sourceCharStart!! - 30, sourceCharEnd = vecino.sourceCharStart)
        }

        listOf(identico, dentro, pisando, pegados).forEach {
            CorpusFixtures.problems(CorpusFixtures.report(it)) shouldContain "RANGE_OVERLAP@div-900-B-1"
        }
        CorpusFixtures.measure(CorpusFixtures.report(identico), "RANGE_OVERLAP", "div-900-B-1")!!
            .shouldContain("1872..1935")
    }

    "RANGE_SPREAD imprime dónde caen las evidencias, y las cifras son las del texto" {
        // No tiene umbral a propósito: todo su valor está en los números, así que hay que fijarlos.
        val report = CorpusFixtures.report(CorpusFixtures.CLEAN)

        CorpusFixtures.measure(report, "RANGE_SPREAD", "div-900 · A") shouldBe
            "5 tramos · 4 párrafos · 15,8 %"
        CorpusFixtures.measure(report, "RANGE_SPREAD", "div-900 · B") shouldBe
            "5 tramos · 4 párrafos · 17,6 %"
    }

    "ECHO mira en los dos sentidos: el enunciado que regala una respuesta anterior" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val respuestaA = doc.questionSets[0].questions[2].let { it.options[it.correctIndex] }

        // La fuga en el sentido que el par no recorre: un ítem posterior cuyo enunciado reproduce
        // la respuesta de uno anterior. Antes pasaba en silencio, que era la mitad de los casos.
        val alReves = CorpusFixtures.mutate("B", 2) { q ->
            q.copy(stem = "${q.stem} Pista: $respuestaA")
        }

        CorpusFixtures.problems(CorpusFixtures.report(alReves)) shouldContain "ECHO@div-900-B-3"
    }

    "SET_VARIANTS: un fichero con una sola variante no sirve para una medida comparable" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val soloA = doc.copy(questionSets = doc.questionSets.take(1))

        CorpusFixtures.problems(CorpusFixtures.report(soloA)) shouldContain "SET_VARIANTS@div-900"
    }

    "SET: el enunciado que contiene una respuesta corta, y la palabra que solo la contiene dentro" {
        val cortaDentro = CorpusFixtures.mutate("A", 4) { q ->
            q.copy(stem = "¿El fondo del estanque es de unos dos dedos o de un palmo largo?")
        }
        // «dos» dentro de «doscientos» no es la respuesta repetida: por eso la coincidencia se
        // exige en frontera de palabra y el suelo puede ser bajo.
        val dentroDeOtra = CorpusFixtures.mutate("A", 4) { q ->
            q.copy(stem = "¿Cuántos dedos de fondo tienen los estanques, dos o doscientos?")
        }

        CorpusFixtures.problems(CorpusFixtures.report(cortaDentro)) shouldContain "SET@div-900-A-5"
        CorpusFixtures.problems(CorpusFixtures.report(dentroDeOtra)) shouldNotContain "SET@div-900-A-5"
    }

    "RETENTION_THIRD: fuera del primer tercio, error" {
        val tarde = CorpusFixtures.mutate("A", 5) { q ->
            q.copy(sourceCharStart = 2400, sourceCharEnd = 2450)
        }

        CorpusFixtures.problems(CorpusFixtures.report(tarde)) shouldContain "RETENTION_THIRD@div-900-A-6"
    }

    "RETENTION_RECENCY: una palabra que vuelve al final delata el ítem" {
        // «madera» sale en el último párrafo, así que preguntarla como retención mide recencia.
        val madera = CorpusFixtures.mutate("A", 5) { q ->
            q.copy(options = listOf("De madera y piedra", q.options[1], q.options[2], q.options[3]), correctIndex = 0)
        }

        CorpusFixtures.problems(CorpusFixtures.report(madera)) shouldContain "RETENTION_RECENCY@div-900-A-6"
    }

    "LITERAL_QUOTE: copiar el texto delata una CAUSAL antes que una LITERAL" {
        val citaLarga = "porque el agua pasa de una terraza a la de abajo sin que nadie la empuje"
        val causal = CorpusFixtures.mutate("A", 3) { q ->
            q.copy(options = listOf(citaLarga, q.options[1], q.options[2], q.options[3]))
        }
        val literal = CorpusFixtures.mutate("A", 0) { q ->
            q.copy(options = listOf("una capa de sal enterrada", q.options[1], q.options[2], q.options[3]))
        }

        withClue("30 caracteres para lo que pide deducir") {
            CorpusFixtures.problems(CorpusFixtures.report(causal)) shouldContain "LITERAL_QUOTE@div-900-A-4"
        }
        withClue("40 para lo explícito: citar en un LITERAL es legítimo hasta cierto punto") {
            CorpusFixtures.problems(CorpusFixtures.report(literal)) shouldNotContain "LITERAL_QUOTE@div-900-A-1"
        }
    }

    "TEMPLATE: el mismo enunciado en las dos variantes" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val clonado = CorpusFixtures.mutate("B", 0) { q ->
            q.copy(stem = doc.questionSets[0].questions[0].stem)
        }

        CorpusFixtures.problems(CorpusFixtures.report(clonado)) shouldContain "TEMPLATE@div-900-A-1"
    }

    "ECHO: dos respuestas que miden la misma cláusula" {
        // La respuesta de B-3 pasa a decir lo mismo que la de A-4, con cinco raíces comunes. Con dos
        // no bastaría: es el guardarraíl que evita que dos respuestas cortas disparen por casualidad.
        val eco = CorpusFixtures.mutate("B", 2) { q ->
            val eco = "Que el agua pasa sola al estanque de abajo"
            q.copy(options = listOf(eco, q.options[1], q.options[2], q.options[3]))
        }

        CorpusFixtures.problems(CorpusFixtures.report(eco)) shouldContain "ECHO@div-900-A-4"
    }

    "TRAP_EVIDENCE y TRAP_LEXICON: una trampa no cita y no nombra lo que dice que no está" {
        val conCita = CorpusFixtures.mutate("A", 6) { q -> q.copy(sourceCharStart = 10, sourceCharEnd = 40) }
        val enElTexto = CorpusFixtures.mutate("A", 6) { q ->
            q.copy(options = q.options.dropLast(1) + "El texto no hablaba de ninguna rasqueta", correctIndex = 3)
        }

        CorpusFixtures.problems(CorpusFixtures.report(conCita)) shouldContain "TRAP_EVIDENCE@div-900-A-7"
        CorpusFixtures.problems(CorpusFixtures.report(enElTexto)) shouldContain "TRAP_LEXICON@div-900-A-7"
    }

    "TRAP_LEXICON no dispara con su propio vocabulario metalingüístico" {
        // «ningún» y «ninguna» son la misma palabra, y la segunda está en la lista que se descuenta.
        // Con la comparación por palabra entera, una trampa que dijera «ningún» disparaba contra el
        // «ninguna» del texto: la regla se acusaba a sí misma.
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val conNingun = doc.copy(
            text = doc.text.replace("No son bancales de cultivo.", "No había ningún bancal de cultivo."),
        ).let { d ->
            d.copy(
                questionSets = d.questionSets.map { set ->
                    set.copy(
                        questions = set.questions.map { q ->
                            if (q.trap) {
                                q.copy(options = q.options.dropLast(1) + "Ningún momento del texto lo decía")
                            } else {
                                q
                            }
                        },
                    )
                },
            )
        }

        CorpusFixtures.problems(CorpusFixtures.report(conNingun)) shouldNotContain "TRAP_LEXICON@div-900-A-7"
    }

    "OPTION_NONE_OF: la fórmula de la trampa en un ítem que puntúa es un error" {
        val colada = CorpusFixtures.mutate("A", 0) { q ->
            q.copy(options = q.options.dropLast(1) + "Ninguna de las tres")
        }

        CorpusFixtures.problems(CorpusFixtures.report(colada)) shouldContain "OPTION_NONE_OF@div-900-A-1"
    }

    "MAIN_IDEA_RANGE: dos ideas principales no pueden citar el mismo tramo" {
        val mismas = CorpusFixtures.doc(CorpusFixtures.CLEAN).let { doc ->
            doc.copy(
                questionSets = doc.questionSets.map { set ->
                    set.copy(
                        questions = set.questions.mapIndexed { i, q ->
                            if (i == 1) q.copy(sourceCharStart = 390, sourceCharEnd = 460) else q
                        },
                    )
                },
            )
        }

        CorpusFixtures.problems(CorpusFixtures.report(mismas)) shouldContain "MAIN_IDEA_RANGE@div-900-A-2"
    }

    "SET: el enunciado que contiene su respuesta, y el ítem descartado" {
        val seResponde = CorpusFixtures.mutate("A", 0) { q ->
            q.copy(stem = "¿Viene de una capa enterrada de un mar antiguo la sal del manantial?")
        }
        val descartado = CorpusFixtures.mutate("A", 0) { q -> q.copy(answerableWithoutText = true) }

        CorpusFixtures.problems(CorpusFixtures.report(seResponde)) shouldContain "SET@div-900-A-1"
        CorpusFixtures.problems(CorpusFixtures.report(descartado)) shouldContain "SET@div-900-A-1"
    }

    "IDS: la firma de la revisión tiene que ser de este texto" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val otroTexto = doc.copy(text = doc.text.replace("La sal que sale", "La sal que sube"))
        val sinHuella = doc.copy(
            questionSets = doc.questionSets.map { it.copy(textSha256 = null) },
        )

        withClue("si el cuerpo cambia, los offsets se mueven y lo revisado deja de valer") {
            CorpusFixtures.problems(CorpusFixtures.report(otroTexto)) shouldContain "IDS@div-900 · A"
        }
        CorpusFixtures.problems(CorpusFixtures.report(sinHuella)) shouldContain "IDS@div-900 · A"
    }

    "IDS: sin sourceUrl, una licencia que no es propia no se puede volver a comprobar" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val ajena = doc.copy(license = CorpusLicense.CC_BY_4_0, sourceUrl = null)

        CorpusFixtures.problems(CorpusFixtures.report(ajena)) shouldContain "IDS@div-900"
    }

    "IDS: el prefijo del identificador tiene que ser el del género" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)

        CorpusFixtures.problems(CorpusFixtures.report(doc.copy(genre = app.lectio.core.model.TextGenre.JURIDICO)))
            .shouldContain("IDS@div-900")
    }

    "SET_VARIANTS: dos conjuntos con la misma letra" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val repetida = doc.copy(questionSets = doc.questionSets.map { it.copy(variant = "A") })

        CorpusFixtures.problems(CorpusFixtures.report(repetida)) shouldContain "SET_VARIANTS@div-900"
    }

    "TEXT_MEASURE: por debajo del suelo de palabras es error; fuera del rango del género, aviso" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val corto = doc.copy(
            text = doc.text.take(500),
            questionSets = doc.questionSets.map { set ->
                set.copy(questions = set.questions.map { it.copy(sourceCharStart = null, sourceCharEnd = null) })
            },
        )
        val casiCorto = doc.copy(
            text = doc.text.take(1800),
            questionSets = doc.questionSets.map { set ->
                set.copy(questions = set.questions.map { it.copy(sourceCharStart = null, sourceCharEnd = null) })
            },
        )

        CorpusFixtures.report(corto).findings
            .filter { it.rule == "TEXT_MEASURE" && it.severity == Severity.ERROR }
            .size shouldBe 1
        CorpusFixtures.report(casiCorto).findings
            .filter { it.rule == "TEXT_MEASURE" && it.severity == Severity.WARNING }
            .size shouldBe 1
    }

    "TEXT_PARAGRAPHS: más de una línea en blanco entre párrafos" {
        // No es cosmética: se cuela sola en cuanto un guion que separa párrafos no es idempotente.
        // Pasó con nar-001, que acabó con treinta y dos saltos entre párrafo y párrafo —el guión
        // leía el fichero ya arreglado y volvía a duplicarlos— y el validador no lo vio, porque solo
        // vigilaba los saltos sueltos. Cada salto de más desplaza todos los offsets de detrás.
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val separador = "\n\n"
        val hinchado = doc.copy(text = doc.text.replace(separador, separador + separador))

        val problemas = CorpusFixtures.problems(CorpusFixtures.report(hinchado))
        problemas shouldContain "TEXT_PARAGRAPHS@div-900"
        CorpusFixtures.problems(CorpusFixtures.report(doc)) shouldNotContain "TEXT_PARAGRAPHS@div-900"
    }

    "TEXT_PARAGRAPHS: un salto de línea suelto" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val suelto = doc.copy(text = doc.text.replaceFirst("\n\n", "\n"))

        CorpusFixtures.problems(CorpusFixtures.report(suelto)) shouldContain "TEXT_PARAGRAPHS@div-900"
    }

    "el tipo declarado manda: cambiar RETENTION por DETAIL apaga su regla" {
        // No es cosmética: el tipo decide qué se le exige al ítem y cuánto pesa en la comprensión.
        val comoDetalle = CorpusFixtures.mutate("A", 5) { q ->
            q.copy(type = QuestionType.DETAIL, sourceCharStart = 2400, sourceCharEnd = 2450)
        }

        CorpusFixtures.problems(CorpusFixtures.report(comoDetalle)) shouldNotContain "RETENTION_THIRD@div-900-A-6"
    }
})
