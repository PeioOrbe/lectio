package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.ChangedSpan
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.CleaningPipeline
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.checkAll

class HyphenationCleanerTest : StringSpec({
    /** Un léxico de prueba: formas en minúscula, como la lista de frecuencias. */
    val lexicon = HyphenLexicon {
        it in setOf(
            "concentración", "memoria", "teórico", "práctico", "ex", "marido", "castilla", "la", "coche",
            "cama", "cochecama", "coche-cama", "de", "y", "es", "alta", "visual", "franco", "alemán", "rápida",
            "él", "sostenida", "co", "pistas",
        )
    }

    /** Las uniones que no están en el léxico pero cuyas sílabas son posibles. */
    val plausibility = SyllablePlausibility { it in setOf("desencadenar", "prey", "copistas") }

    fun cleaner(decisions: Map<String, Boolean> = emptyMap()) =
        HyphenationCleaner(lexicon, plausibility, decisions = decisions)

    fun body(doc: DocumentModel): String = DocumentComposer.compose(doc).body

    fun lines(vararg lines: TextLine): DocumentModel = Docs.doc(Docs.page(0).copy(lines = lines.toList()))

    "las cinco reglas de docs/05 §3.4, en su orden" {
        listOf(
            // 1) la unión está en el léxico y la forma con guion no
            Triple("concen-", "tración", Rejoin.Join("concentración")),
            Triple("Concen-", "tración", Rejoin.Join("Concentración")),
            // la 1 va antes que la 2: una palabra en mayúsculas se une igual
            Triple("MEMO-", "RIA", Rejoin.Join("MEMORIA")),
            // con las dos formas en el léxico, la 1 no decide
            Triple("coche-", "cama", Rejoin.Keep("coche-cama")),
            // 2) la segunda parte empieza en mayúscula
            Triple("Castilla-", "La", Rejoin.Keep("Castilla-La")),
            // 3) las dos partes son palabras, y ninguna de menos de tres letras
            Triple("teórico-", "práctico", Rejoin.Keep("teórico-práctico")),
            // «co» y «pistas» están las dos en la lista de 50.000 formas, y «co-pistas» no es un compuesto:
            // con la parte corta, la 3 no decide y la 4 propone unir (fixture notas-al-pie, 20-09-2026)
            Triple("co-", "pistas", Rejoin.Join("copistas", 0.6)),
            // «ex-marido» es el ejemplo de docs/05 §3.4, pero con la lista de verdad lo une la regla 1,
            // porque «exmarido» está en ella: la RAE lo escribe junto. Aquí, sin él en el léxico de
            // prueba ni en la plausibilidad, cae en la 5 y se conserva con confianza baja
            Triple("ex-", "marido", Rejoin.Keep("ex-marido", 0.4)),
            // 4) solo las sílabas: unir con confianza 0,6
            Triple("desen-", "cadenar", Rejoin.Join("desencadenar", 0.6)),
            // 5) nada la reconoce: conservar con confianza 0,4
            Triple("xq-", "zt", Rejoin.Keep("xq-zt", 0.4)),
            // sin guion no hay nada que unir
            Triple("concen", "tración", Rejoin.NoChange),
        ).forAll { (prev, next, expected) -> rejoinHyphenated(prev, next, lexicon, plausibility) shouldBe expected }
    }

    "concen-/tración se une (docs/05 §3.4)" {
        val doc = Docs.doc(Docs.page(0, "El cerebro humano puede procesar la concen-", "tración visual."))
        val result = cleaner().clean(doc)
        body(result.doc) shouldBe "El cerebro humano puede procesar la concentración visual."
        val change = result.changed.single()
        change.cleanerId shouldBe CleanerIds.HYPHENATION
        change.pageIndex shouldBe 0
        change.before shouldBe "concen-|tración"
        change.after shouldBe "concentración"
        change.confidence shouldBe 1.0
        change.applied shouldBe true
        result.affected shouldBe 1
        result.confidence shouldBe 1.0
        result.doc.pages[0].lines[0].breakAfter shouldBe LineBreak.NONE
    }

    "teórico-práctico y Castilla-La Mancha se conservan en la misma página" {
        val doc = Docs.doc(
            Docs.page(
                3,
                "Es un curso teórico-",
                "práctico que se imparte en Castilla-",
                "La Mancha desde hace años; la concen-",
                "tración es alta.",
            ),
        )
        val result = cleaner().clean(doc)
        body(result.doc) shouldBe "Es un curso teórico-práctico que se imparte en Castilla-La Mancha desde hace " +
            "años; la concentración es alta."
        result.changed.map { it.after } shouldContainExactly listOf("teórico-práctico", "Castilla-La", "concentración")
        result.changed.forAll {
            it.applied shouldBe true
            it.pageIndex shouldBe 3
        }
        result.affected shouldBe 1
    }

    "una unión solo plausible queda propuesta y se aplica con la decisión del usuario (docs/10 §62b)" {
        val doc = Docs.doc(Docs.page(0, "Las cadenas pueden desen-", "cadenar reacciones."))
        val proposed = cleaner().clean(doc)
        val change = proposed.changed.single()
        change.applied shouldBe false
        change.confidence shouldBe 0.6
        change.after shouldBe "desencadenar"
        proposed.affected shouldBe 0
        proposed.confidence shouldBe 0.6
        // se conserva el guion en una sola palabra, que es mejor que dos
        body(proposed.doc) shouldBe "Las cadenas pueden desen-cadenar reacciones."
        CleaningPipeline(listOf(cleaner())).run(doc).pendingChanges.single().key shouldBe change.key

        val confirmed = cleaner(mapOf(change.key to true)).clean(doc)
        body(confirmed.doc) shouldBe "Las cadenas pueden desencadenar reacciones."
        confirmed.changed.single().applied shouldBe true
        confirmed.affected shouldBe 1
        confirmed.confidence shouldBe 1.0
    }

    "decidir que no deshace también una unión automática, y decidir que sí une lo conservado" {
        val doc = Docs.doc(Docs.page(0, "la concen-", "tración y el curso teórico-", "práctico."))
        val (join, keep) = cleaner().clean(doc).changed.map { it.key }
        val flipped = cleaner(mapOf(join to false, keep to true)).clean(doc)
        body(flipped.doc) shouldBe "la concen-tración y el curso teóricopráctico."
        flipped.changed.map { it.after } shouldContainExactly listOf("concen-tración", "teóricopráctico")
        flipped.changed.forAll { it.applied shouldBe true }
        flipped.affected shouldBe 1
    }

    "un compuesto cortado por una sílaba conserva su guion y pierde el del corte" {
        val doc = Docs.doc(Docs.page(0, "el acuerdo franco-ale-", "mán y el ex-ma-", "rido de ella."))
        val result = cleaner().clean(doc)
        body(result.doc) shouldBe "el acuerdo franco-alemán y el ex-marido de ella."
        result.changed.map { it.before } shouldContainExactly listOf("franco-ale-|mán", "ex-ma-|rido")
        result.changed.map { it.after } shouldContainExactly listOf("franco-alemán", "ex-marido")
        result.changed.forAll {
            it.confidence shouldBe 1.0
            it.applied shouldBe true
        }
        result.affected shouldBe 2
    }

    "un compuesto cortado por una sílaba de su primera parte se une igual (docs/05 §3.4)" {
        // «teó-» / «rico-práctico»: las reglas ven «teó-» / «rico», la 1 une «teórico» y el resto del
        // compuesto se añade detrás. Con la palabra entera, «teórico-práctico» no está en la lista de
        // frecuencias, ninguna regla la reconocía y se quedaba «teó-rico-práctico» con confianza 0,4.
        val doc = Docs.doc(Docs.page(0, "un curso teó-", "rico-práctico de memoria."))
        val result = cleaner().clean(doc)
        body(result.doc) shouldBe "un curso teórico-práctico de memoria."
        val change = result.changed.single()
        change.before shouldBe "teó-|rico-práctico"
        change.after shouldBe "teórico-práctico"
        change.confidence shouldBe 1.0
        change.applied shouldBe true
        result.affected shouldBe 1
    }

    "un compuesto cortado en su guion conserva los dos, y uno cortado entre dos guiones se une por dentro" {
        val doc = Docs.doc(
            Docs.page(
                0,
                // el corte cae en el guion del compuesto: la regla 3 conserva, y «-ruso» va detrás
                "un curso teórico-",
                "práctico-ruso y el acuerdo franco-ale-",
                // las dos partes compuestas: «franco-» delante y «-ruso» detrás de «alemán»
                "mán-ruso de ella.",
            ),
        )
        val result = cleaner().clean(doc)
        body(result.doc) shouldBe "un curso teórico-práctico-ruso y el acuerdo franco-alemán-ruso de ella."
        result.changed.map { it.after } shouldContainExactly listOf("teórico-práctico-ruso", "franco-alemán-ruso")
        result.changed.forAll {
            it.confidence shouldBe 1.0
            it.applied shouldBe true
        }
        result.affected shouldBe 1
    }

    "un guion que cierra un inciso abierto con « -» no es un corte, salvo que la unión sea una palabra" {
        listOf(
            Docs.doc(Docs.page(0, "—Ven aquí -dijo él-", "y no tardes.")),
            Docs.doc(Docs.page(0, "—Ven aquí -dijo él-", "Luego se fue.")),
            // con el inciso abierto, una unión solo plausible no llega a proponerse: el guion lo cierra
            Docs.doc(Docs.page(0, "Lo dijo -con desen-", "cadenar prisa- y se fue.")),
        ).forAll { doc ->
            val result = cleaner().clean(doc)
            result.changed.shouldBeEmpty()
            result.doc shouldBe doc
        }
        // la unión del léxico sí es un corte, aunque haya un inciso abierto
        body(cleaner().clean(Docs.doc(Docs.page(0, "—Ven -dijo que la concen-", "tración importa-."))).doc) shouldBe
            "—Ven -dijo que la concentración importa-."
        // un inciso ya cerrado en la línea no cambia nada
        body(cleaner().clean(Docs.doc(Docs.page(0, "—Ven -dijo él- al curso teórico-", "práctico."))).doc) shouldBe
            "—Ven -dijo él- al curso teórico-práctico."
    }

    "una palabra rota entre dos páginas se une aunque haya una nota al pie en medio" {
        val doc = Docs.doc(
            Docs.page(4).copy(
                lines = listOf(
                    line("la memoria de trabajo y la concen-"),
                    line("1 Véase el capítulo 2.", y = 540f, fontSize = 8f, role = LineRole.FOOTNOTE),
                ),
            ),
            Docs.page(5, "tración sostenida."),
        )
        val result = cleaner().clean(doc)
        result.changed.single().pageIndex shouldBe 4
        val composed = DocumentComposer.compose(result.doc)
        composed.body shouldBe "la memoria de trabajo y la concentración sostenida."
        composed.footnotes shouldContainExactly listOf("1 Véase el capítulo 2.")
    }

    "los signos de apertura y de cierre no son parte de las palabras" {
        val doc = Docs.doc(Docs.page(0, "Lo llamó («concen-", "tración»), y siguió."))
        val result = cleaner().clean(doc)
        result.changed.single().before shouldBe "concen-|tración"
        body(result.doc) shouldBe "Lo llamó («concentración»), y siguió."
    }

    "solo cuenta un guion pegado a una letra al final de una línea que no acaba párrafo" {
        listOf(
            Docs.doc(Docs.page(0, "el precio -", "bajo")),
            Docs.doc(Docs.page(0, "dijo él —", "y se fue")),
            Docs.doc(Docs.page(0, "la concen-")),
            Docs.doc(Docs.page(0, "la concen-", "—dijo García.")),
            Docs.doc(Docs.page(0, "la concen-", "   ")),
            lines(line("la concen-", breakAfter = LineBreak.PARAGRAPH), line("tración")),
            lines(line("la concen-"), line("Capítulo 2", role = LineRole.HEADING, headingLevel = 1), line("tración")),
        ).forAll { doc ->
            val result = cleaner().clean(doc)
            result.changed.shouldBeEmpty()
            result.doc shouldBe doc
        }
    }

    "un intervalo entre cifras conserva su guion y se une sin espacio, sin preguntar al léxico" {
        listOf(
            Triple(arrayOf("entre 1990-", "1995 hubo cambios."), "entre 1990-1995 hubo cambios.", "1990-|1995"),
            Triple(arrayOf("véanse las pp. 45-", "67 y 70."), "véanse las pp. 45-67 y 70.", "45-|67"),
            Triple(arrayOf("del 12-", "15 de mayo"), "del 12-15 de mayo", "12-|15"),
            Triple(arrayOf("los años (1990-", "1995)."), "los años (1990-1995).", "1990-|1995"),
        ).forAll { (rows, expected, before) ->
            val result = cleaner().clean(Docs.doc(Docs.page(2, *rows)))
            body(result.doc) shouldBe expected
            val change = result.changed.single()
            change.before shouldBe before
            change.after shouldBe before.replace("|", "")
            change.confidence shouldBe 1.0
            change.applied shouldBe true
            // se conserva el guion: no es una unión
            result.affected shouldBe 0
            result.confidence shouldBe 1.0
        }
    }

    "un guion tras una cifra sin cifra detrás, o separado de ella, no es un intervalo" {
        listOf(
            Docs.doc(Docs.page(0, "en el año 1990-", "y después")),
            Docs.doc(Docs.page(0, "entre 1990 -", "1995")),
            Docs.doc(Docs.page(0, "entre 1990-", "—1995")),
            lines(line("entre 1990-", breakAfter = LineBreak.PARAGRAPH), line("1995")),
        ).forAll { doc ->
            val result = cleaner().clean(doc)
            result.changed.shouldBeEmpty()
            result.doc shouldBe doc
        }
    }

    "el guion repetido de la RAE es un compuesto: queda un guion y el de la línea siguiente se va" {
        listOf(
            Triple(
                arrayOf("Es un curso teórico-", "-práctico que se imparte."),
                "teórico-|-práctico",
                "teórico-práctico",
            ),
            // aunque el léxico no conozca las partes, y con la segunda en mayúscula
            Triple(arrayOf("un análisis físico-", "-químico del agua"), "físico-|-químico", "físico-químico"),
            Triple(arrayOf("vive en Castilla-", "  -La Mancha."), "Castilla-|-La", "Castilla-La"),
        ).forAll { (rows, before, after) ->
            val doc = Docs.doc(Docs.page(0, *rows))
            val result = cleaner().clean(doc)
            body(result.doc) shouldBe rows[0] + rows[1].trimStart().drop(1)
            val change = result.changed.single()
            change.before shouldBe before
            change.after shouldBe after
            change.confidence shouldBe 1.0
            change.applied shouldBe true
            result.affected shouldBe 0
            // el usuario puede quitar también el guion que queda
            body(cleaner(mapOf(change.key to true)).clean(doc).doc) shouldBe
                rows[0].dropLast(1) + rows[1].trimStart().drop(1)
        }
    }

    "el guion de un diálogo no es un guion repetido: ni tras un inciso ni sin ser compuesto" {
        listOf(
            Docs.doc(Docs.page(0, "—Ven aquí -dijo él-", "-Hola, ¿qué tal?")),
            // sin inciso ninguno: una segunda parte en mayúscula tras una primera en minúscula no es
            // un compuesto, es el parlamento siguiente
            Docs.doc(Docs.page(0, "no me lo dijo ella-", "-Pero yo lo sabía.")),
        ).forAll { doc ->
            val result = cleaner().clean(doc)
            result.changed.shouldBeEmpty()
            result.doc shouldBe doc
        }
    }

    "el inciso se mide sobre el párrafo: el « -» que lo abre puede estar líneas más arriba" {
        // «réplica-» cierra el inciso que abrió « -respondió» dos líneas antes, y «-Pero» es la raya
        // del parlamento siguiente: ni corte ni guion repetido, y el diálogo se queda como estaba
        val dialogue = Docs.doc(
            Docs.page(
                0,
                "—Ya lo sé -respondió ella con una voz que no",
                "admitía la menor réplica-",
                "-Pero no me lo dijiste.",
            ),
        )
        val untouched = cleaner().clean(dialogue)
        untouched.changed.shouldBeEmpty()
        untouched.doc shouldBe dialogue

        // con el inciso todavía abierto, una unión solo plausible tampoco llega a proponerse
        val open = Docs.doc(
            Docs.page(0, "Lo dijo -con mucha prisa y con", "muchas ganas de desen-", "cadenar la reacción"),
        )
        cleaner().clean(open).changed.shouldBeEmpty()

        // cerrado en su línea, o con la frase acabada en medio, el mismo corte vuelve a proponerse
        listOf(
            arrayOf("Lo dijo -con mucha prisa- y con", "muchas ganas de desen-", "cadenar la reacción"),
            arrayOf("Lo dijo -con mucha prisa.", "Luego quiso desen-", "cadenar la reacción"),
        ).forAll { rows ->
            val change = cleaner().clean(Docs.doc(Docs.page(0, *rows))).changed.single()
            change.after shouldBe "desencadenar"
            change.applied shouldBe false
        }
    }

    "conservar el guion de un guion repetido dice que no era un compuesto: no cambia nada" {
        val doc = Docs.doc(Docs.page(0, "un análisis físico-", "-químico del agua"))
        val proposed = cleaner().clean(doc).changed.single()
        val result = cleaner(mapOf(proposed.key to false)).clean(doc)
        // las dos líneas se quedan como estaban, con sus dos guiones y con su salto
        result.doc shouldBe doc
        body(result.doc) shouldBe "un análisis físico-\n-químico del agua"
        result.affected shouldBe 0
        result.confidence shouldBe 1.0
        val change = result.changed.single()
        change.before shouldBe "físico-|-químico"
        change.after shouldBe change.before
        change.confidence shouldBe 1.0
        change.applied shouldBe true
    }

    "las notas y la bibliografía se reúnen cada una en su flujo, sin mezclarse con el cuerpo" {
        fun note(
            text: String,
            y: Float,
            breakAfter: LineBreak,
        ) = line(text, y = y, fontSize = 8f, role = LineRole.FOOTNOTE, breakAfter = breakAfter)
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    line("El cerebro puede procesar la concen-"),
                    note("1 La memoria y la concen-", y = 520f, breakAfter = LineBreak.SPACE),
                    note("tración sostenida.", y = 530f, breakAfter = LineBreak.PARAGRAPH),
                    note("2 Véase la concen-", y = 540f, breakAfter = LineBreak.PARAGRAPH),
                ),
            ),
            Docs.page(1).copy(
                lines = listOf(
                    line("tración visual."),
                    line("Bibliografía", role = LineRole.BIBLIOGRAPHY, breakAfter = LineBreak.PARAGRAPH),
                    line(
                        "García, J. (1998). La atención soste-",
                        role = LineRole.BIBLIOGRAPHY,
                        breakAfter = LineBreak.SPACE,
                    ),
                    line("nida. Madrid: Cátedra, pp. 45-", role = LineRole.BIBLIOGRAPHY, breakAfter = LineBreak.SPACE),
                    line("67.", role = LineRole.BIBLIOGRAPHY, breakAfter = LineBreak.PARAGRAPH),
                ),
            ),
        )
        val result = cleaner().clean(doc)
        val composed = DocumentComposer.compose(result.doc)
        composed.body shouldBe "El cerebro puede procesar la concentración visual."
        // la nota 2 acaba en guion y acaba nota: no se une con nada
        composed.footnotes shouldContainExactly listOf(
            "1 La memoria y la concentración sostenida.",
            "2 Véase la concen-",
        )
        composed.bibliography shouldContainExactly listOf(
            "Bibliografía",
            "García, J. (1998). La atención sostenida. Madrid: Cátedra, pp. 45-67.",
        )
        result.changed.map { it.key } shouldContainExactly listOf(
            "0:concen-|tración#0",
            "nota:0:concen-|tración#0",
            "bib:1:soste-|nida#0",
            "bib:1:45-|67#0",
        )
        result.affected shouldBe 3

        // la decisión del usuario sobre la nota no toca el cuerpo, aunque el par sea el mismo
        val kept = DocumentComposer.compose(cleaner(mapOf("nota:0:concen-|tración#0" to false)).clean(doc).doc)
        kept.footnotes.first() shouldBe "1 La memoria y la concen-tración sostenida."
        kept.body shouldBe composed.body
    }

    "el guion blando que deja la normalización es un corte seguro" {
        val soft = Char(0x00AD)
        val doc = Docs.doc(Docs.page(0, "la concen$soft", "tración visual."))
        val result = cleaner().clean(doc)
        body(result.doc) shouldBe "la concentración visual."
        val change = result.changed.single()
        change.before shouldBe "concen-|tración"
        change.confidence shouldBe 1.0
        // si el usuario lo conserva, queda un guion visible y no uno blando
        body(cleaner(mapOf(change.key to false)).clean(doc).doc) shouldBe "la concen-tración visual."
    }

    "el guion Unicode y las tildes combinantes cuentan, por si la normalización está apagada" {
        val hyphen = Char(0x2010)
        val doc = Docs.doc(Docs.page(0, "un curso teórico$hyphen", "práctico y la concen$hyphen", "tración."))
        body(cleaner().clean(doc).doc) shouldBe "un curso teórico${hyphen}práctico y la concentración."

        // «rá-» en NFD: la «a» y la tilde combinante (U+0301) antes del guion
        val acute = Char(0x0301)
        val decomposed = Docs.doc(Docs.page(3, "una lectura ra$acute-", "pida y sin pausa."))
        val result = cleaner().clean(decomposed)
        body(result.doc) shouldBe "una lectura ra${acute}pida y sin pausa."
        val change = result.changed.single()
        change.before shouldBe "rá-|pida"
        change.after shouldBe "rápida"
        change.applied shouldBe true
        // la clave es la misma que con el texto normalizado
        change.key shouldBe
            cleaner().clean(Docs.doc(Docs.page(3, "una lectura rá-", "pida y sin pausa."))).changed.single().key
        body(cleaner().clean(Docs.doc(Docs.page(0, "la ra$acute$hyphen", "pida"))).doc) shouldBe "la ra${acute}pida"
    }

    "la clave no cambia si aparecen líneas antes, y distingue dos cortes iguales en la misma página" {
        val lines = arrayOf("la concen-", "tración y otra vez la concen-", "tración.")
        fun keys(doc: DocumentModel) = cleaner().clean(doc).changed.map { it.key }
        val plain = keys(Docs.doc(Docs.page(7, *lines)))
        plain shouldHaveSize 2
        plain[0] shouldNotBe plain[1]
        // la cabecera que un limpiador anterior dejó al apagarlo no cambia las claves
        keys(Docs.doc(Docs.page(7, "Capítulo 3 · La memoria", *lines))) shouldBe plain
        // el mismo par en otra página es otro corte
        keys(Docs.doc(Docs.page(8, *lines))).forAll { it shouldNotBe plain[0] }
    }

    "unir quita el guion de su trozo sin tocar los demás; el trozo que se queda vacío se va con su ancho" {
        val runs = listOf(
            TextRun("la memoria y la ", x = 50f, width = 80f, fontSize = 11f),
            TextRun("concen", x = 130f, width = 32f, fontSize = 11f, isBold = true),
            TextRun("-", x = 162f, width = 4f, fontSize = 11f),
        )
        val doc = Docs.doc(Docs.page(0).copy(lines = listOf(TextLine(runs), line("tración."))))
        val joined = cleaner().clean(doc).doc.pages[0].lines[0]
        joined.runs shouldContainExactly runs.take(2)
        joined.breakAfter shouldBe LineBreak.NONE
        // el borde derecho retrocede hasta el del trozo anterior
        joined.right shouldBe 162f

        // dentro de un solo trozo, el guion se quita y el trozo conserva su posición y su ancho
        val single = TextLine(listOf(TextRun("la concen-", x = 50f, width = 52f)))
        val inRun = cleaner().clean(
            Docs.doc(Docs.page(0).copy(lines = listOf(single, line("tración.")))),
        ).doc.pages[0].lines[0]
        inRun.text shouldBe "la concen"
        inRun.x shouldBe single.x
        inRun.width shouldBe single.width
        inRun.breakAfter shouldBe LineBreak.NONE
    }

    "las palabras del léxico cortadas por sílabas se reúnen y el texto vuelve a ser el original (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(minWords = 100, maxWords = 900)) { text ->
            val paragraphs = ProseLayout.paragraphs(text)
            val set = ProseLayout.set(paragraphs, hyphenate = true)
            val hyphenation = HyphenationCleaner(ProseLayout.lexiconOf(paragraphs), { false })
                .clean(ProseLayout.doc(set, justified = true))
            val result = ParagraphCleaner().clean(hyphenation.doc)
            DocumentComposer.compose(result.doc).body shouldBe paragraphs.joinToString("\n")
            hyphenation.affected shouldBe set.count { it.cut == ProseLayout.Cut.SYLLABLE }
            hyphenation.changed.size shouldBe set.count { it.cut != ProseLayout.Cut.NONE }
            hyphenation.changed.forAll { it.applied shouldBe true }
        }
    }

    "el limpiador se identifica y valida su configuración" {
        cleaner().id shouldBe CleanerIds.HYPHENATION
        shouldThrow<IllegalArgumentException> { HyphenationConfig(autoJoinThreshold = 1.5) }
        // con el umbral en 0,5 la unión de la regla 4 ya se aplica sola
        val doc = Docs.doc(Docs.page(0, "Las cadenas pueden desen-", "cadenar reacciones."))
        val eager = HyphenationCleaner(lexicon, plausibility, HyphenationConfig(autoJoinThreshold = 0.5))
        eager.clean(doc).changed.single() shouldBe ChangedSpan(
            cleanerId = CleanerIds.HYPHENATION,
            key = cleaner().clean(doc).changed.single().key,
            pageIndex = 0,
            before = "desen-|cadenar",
            after = "desencadenar",
            confidence = 0.6,
            applied = true,
        )
    }

    "un hueco entre las páginas elegidas no une la palabra cortada (docs/05 §5)" {
        // rango con hueco, como «12-18, 25»: la última línea de una página y la primera de la otra
        val conHueco = Docs.doc(Docs.page(17, "El texto acaba en concen-"), Docs.page(24, "tración visual."))
        body(cleaner().clean(conHueco).doc) shouldBe "El texto acaba en concen-\ntración visual."

        // y con las dos páginas seguidas, la misma palabra sí se une
        val seguidas = Docs.doc(Docs.page(17, "El texto acaba en concen-"), Docs.page(18, "tración visual."))
        body(cleaner().clean(seguidas).doc) shouldBe "El texto acaba en concentración visual."
    }
})
