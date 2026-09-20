package app.lectio.tools.corpus

import app.lectio.core.model.QuestionType
import app.lectio.core.model.corpus.CorpusLicense
import app.lectio.core.model.corpus.CorpusSchema

/**
 * Lo que se puede demostrar sobre la composición de un fichero: identificadores, cuentas, tipos,
 * párrafos y cifras. Todo lo de aquí es aritmética o comparación de cadenas, así que es ERROR
 * cuando falla: no hay juicio que hacer.
 */
object StructureRules {

    private val ID_FORM = Regex("""^[a-z]{3}-\d{3}$""")
    private val DATE_FORM = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val SHA256_FORM = Regex("""^[0-9a-f]{64}$""")

    /** Lo que se enseña de una huella para poder compararla de un vistazo. */
    private const val SHA_PREVIEW = 8

    fun ids(ctx: RuleContext): List<Finding> {
        val out = mutableListOf<Finding>()
        val doc = ctx.doc
        val scope = Scope.Text(doc.id)

        if (!ID_FORM.matches(doc.id)) {
            out += Finding("IDS", Severity.ERROR, scope, "«${doc.id}» no tiene la forma {pre}-{NNN}")
        }
        if (ctx.fileName != "${doc.id}.json") {
            out += Finding(
                "IDS",
                Severity.ERROR,
                scope,
                "el fichero se llama «${ctx.fileName}» y el identificador es «${doc.id}»: tienen que coincidir",
            )
        }
        val declared = CorpusSchema.genreOfId(doc.id)
        if (declared != null && declared != doc.genre) {
            out += Finding(
                "IDS",
                Severity.ERROR,
                scope,
                "el prefijo del identificador anuncia $declared y el género declarado es ${doc.genre}",
            )
        } else if (declared == null) {
            out += Finding("IDS", Severity.ERROR, scope, "el prefijo de «${doc.id}» no es el de ningún género")
        }
        if (doc.language != "es") {
            out += Finding("IDS", Severity.ERROR, scope, "en la v1 el corpus es solo español: «${doc.language}»")
        }
        if (doc.revision < 1) {
            out += Finding("IDS", Severity.ERROR, scope, "revision tiene que ser 1 o más")
        }
        if (doc.attribution.isBlank()) {
            out += Finding("IDS", Severity.ERROR, scope, "attribution está vacía: es la línea que hay que enseñar")
        }
        if (doc.title.isBlank()) {
            out += Finding("IDS", Severity.ERROR, scope, "title está vacío")
        }
        if (doc.license != CorpusLicense.PROPIO && doc.sourceUrl.isNullOrBlank()) {
            out += Finding(
                "IDS",
                Severity.ERROR,
                scope,
                "con licencia ${doc.license} hace falta sourceUrl: el fichero original no se copia y sin la " +
                    "URL la licencia no se puede volver a comprobar",
            )
        }
        out += reviewSignature(ctx)
        out += questionIds(ctx)
        return out
    }

    /** La firma de la revisión: quién, cuándo y sobre qué texto. Es lo que sostiene la calidad A. */
    private fun reviewSignature(ctx: RuleContext): List<Finding> = ctx.doc.questionSets.flatMap { set ->
        val scope = Scope.Set(ctx.doc.id, set.variant)
        val out = mutableListOf<Finding>()
        val signed = !set.reviewedBy.isNullOrBlank()
        if (!signed) {
            out += Finding(
                "IDS",
                Severity.WARNING,
                scope,
                "sin reviewedBy: es un borrador. Un ítem que no ha revisado una persona no es calidad A " +
                    "(docs/06 §2.4), y el cargador no lo acepta",
            )
        }
        if (signed && set.reviewedAt?.let { DATE_FORM.matches(it) } != true) {
            out += Finding("IDS", Severity.ERROR, scope, "reviewedAt tiene que ser YYYY-MM-DD: «${set.reviewedAt}»")
        }
        if (signed) {
            val expected = sha256(ctx.doc.text)
            when {
                set.textSha256 == null ->
                    out += Finding(
                        "IDS",
                        Severity.ERROR,
                        scope,
                        "falta textSha256. Sin la huella, que el texto no cambie no se puede comprobar: " +
                            "es $expected",
                        measure = expected,
                    )
                !SHA256_FORM.matches(set.textSha256!!) ->
                    out += Finding("IDS", Severity.ERROR, scope, "textSha256 no es un SHA-256 en minúsculas")
                set.textSha256 != expected ->
                    out += Finding(
                        "IDS",
                        Severity.ERROR,
                        scope,
                        "esta revisión es de otro texto: el cuerpo ha cambiado desde que se firmó, así que " +
                            "los offsets se han movido y hay que volver a revisar el conjunto",
                        measure = "firmado ${set.textSha256!!.take(SHA_PREVIEW)}…, " +
                            "actual ${expected.take(SHA_PREVIEW)}…",
                    )
            }
        }
        out
    }

    private fun questionIds(ctx: RuleContext): List<Finding> = ctx.doc.questionSets.flatMap { set ->
        set.questions.mapIndexedNotNull { index, q ->
            val expected = "${ctx.doc.id}-${set.variant}-${index + 1}"
            if (q.id == expected) {
                null
            } else {
                Finding(
                    "IDS",
                    Severity.ERROR,
                    Scope.Item(q.id),
                    "el identificador tendría que ser «$expected» por su posición en el conjunto",
                )
            }
        }
    }

    fun set(ctx: RuleContext): List<Finding> = ctx.doc.questionSets.flatMap { set ->
        val scope = Scope.Set(ctx.doc.id, set.variant)
        val out = mutableListOf<Finding>()

        if (set.questions.size != CorpusSchema.QUESTIONS_PER_SET) {
            out += Finding(
                "SET",
                Severity.ERROR,
                scope,
                "${set.questions.size} preguntas: el conjunto son ${CorpusSchema.QUESTIONS_PER_SET}, " +
                    "seis que puntúan y una trampa",
            )
        }
        val traps = set.questions.filter { it.trap }
        when {
            traps.size != 1 ->
                out += Finding("SET", Severity.ERROR, scope, "${traps.size} trampas: tiene que haber una (§78b)")
            set.questions.last() != traps.single() ->
                out += Finding("SET", Severity.ERROR, scope, "la trampa no es el último ítem del conjunto")
        }
        val scoringTypes = set.questions.filterNot { it.trap }.map { it.type }
        val missing = QuestionType.entries - scoringTypes.toSet()
        val repeated = scoringTypes.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        if (missing.isNotEmpty() || repeated.isNotEmpty()) {
            out += Finding(
                "SET",
                Severity.ERROR,
                scope,
                "los seis ítems que puntúan tienen que ser uno de cada tipo; faltan $missing y se repiten " +
                    "$repeated. Es lo que mantiene Σpesos en ${Fmt.n(CorpusSchema.WEIGHT_SUM, 1)} en todo " +
                    "el corpus y " +
                    "hace comparable la comprensión entre textos sin renormalizar",
                measure = "Σpesos = " + Fmt.n(scoringTypes.sumOf { it.defaultWeight }, 1),
            )
        }
        out += set.questions.flatMap { question(ctx, it) }
        out
    }

    private fun question(
        ctx: RuleContext,
        q: app.lectio.core.model.corpus.CorpusQuestion,
    ): List<Finding> {
        val scope = Scope.Item(q.id)
        val out = mutableListOf<Finding>()
        if (q.options.size != CorpusSchema.OPTIONS_PER_QUESTION) {
            out += Finding("SET", Severity.ERROR, scope, "${q.options.size} opciones: son cuatro (§75b)")
        }
        if (q.options.distinct().size != q.options.size) {
            out += Finding("SET", Severity.ERROR, scope, "hay dos opciones iguales")
        }
        q.options.filter { it.length < 2 }.forEach {
            out += Finding("SET", Severity.ERROR, scope, "la opción «$it» no llega a dos caracteres")
        }
        if (q.correctIndex !in q.options.indices) {
            out += Finding("SET", Severity.ERROR, scope, "correctIndex ${q.correctIndex} no señala ninguna opción")
        }
        if (q.stem.length < ctx.thresholds.stemMinChars) {
            out += Finding(
                "SET",
                Severity.ERROR,
                scope,
                "el enunciado tiene ${q.stem.length} caracteres y el mínimo son ${ctx.thresholds.stemMinChars} (§3.3)",
            )
        }
        val correct = ctx.correctOption(q)
        val canonicalCorrect = Normalize.canonical(correct)
        // En frontera de palabra: «dos» dentro de «doscientos» no es la respuesta repetida, y sin
        // esto el suelo tenía que ser alto y dejaba fuera justo los DETAIL y las RETENTION, que son
        // los tipos de respuesta corta.
        val stemWords = " ${Normalize.canonical(q.stem)} "
        if (canonicalCorrect.length >= ctx.thresholds.verbatimMinChars &&
            stemWords.contains(" $canonicalCorrect ")
        ) {
            out += Finding(
                "SET",
                Severity.ERROR,
                scope,
                "el enunciado contiene la respuesta correcta: se responde sola",
            )
        }
        if (q.answerableWithoutText) {
            out += Finding(
                "SET",
                Severity.ERROR,
                scope,
                "answerableWithoutText es true: el ítem mide conocimiento previo y no entra en el corpus",
            )
        }
        return out
    }

    fun setVariants(ctx: RuleContext): List<Finding> {
        val variants = ctx.doc.questionSets.map { it.variant }
        val scope = Scope.Text(ctx.doc.id)
        val out = mutableListOf<Finding>()
        if (variants.distinct().size != variants.size) {
            out += Finding("SET_VARIANTS", Severity.ERROR, scope, "hay dos conjuntos con la misma variante")
        }
        if (variants != variants.sorted()) {
            out += Finding("SET_VARIANTS", Severity.ERROR, scope, "los conjuntos van en orden: $variants")
        }
        variants.filterNot { it in ALLOWED_VARIANTS }.forEach {
            out += Finding("SET_VARIANTS", Severity.ERROR, scope, "variante «$it»: solo A, B o C")
        }
        if ("A" !in variants || "B" !in variants) {
            out += Finding(
                "SET_VARIANTS",
                Severity.ERROR,
                scope,
                "faltan conjuntos: el MVP escribe A y B, y una medida comparable gasta los dos del " +
                    "mismo texto a la vez (docs/06 §2.4). Hay $variants",
            )
        }
        if ("C" !in variants) {
            out += Finding(
                "SET_VARIANTS",
                Severity.INFO,
                scope,
                "sin variante C: este texto no sirve para las ventanas diferidas del §7, que son de la fase 7",
            )
        }
        return out
    }

    fun textParagraphs(ctx: RuleContext): List<Finding> {
        val out = mutableListOf<Finding>()
        val scope = Scope.Text(ctx.doc.id)
        val singles = ctx.analysis.singleLineBreaks()
        if (singles.isNotEmpty()) {
            out += Finding(
                "TEXT_PARAGRAPHS",
                Severity.ERROR,
                scope,
                "${Fmt.count(singles.size, "salto de línea suelto", "saltos de línea sueltos")}: los " +
                    "párrafos se separan con una línea en blanco. El primero, en el párrafo " +
                    "${ctx.analysis.paragraphOf(singles.first())}",
                measure = "${singles.size} sueltos · " +
                    "${Fmt.count(ctx.analysis.paragraphs.size, "párrafo", "párrafos")}",
            )
        }
        // Más de una línea en blanco entre dos párrafos. Parece cosmética y no lo es: se cuela sola
        // en cuanto un guion que separa párrafos no es idempotente —pasó, y un fichero acabó con
        // treinta y dos saltos entre párrafo y párrafo sin que nada se pusiera rojo—, y cada salto
        // de más desplaza todos los offsets que vienen detrás.
        val demasiados = Regex("\n{3,}").findAll(ctx.doc.text).map { it.value.length }.toList()
        if (demasiados.isNotEmpty()) {
            out += Finding(
                "TEXT_PARAGRAPHS",
                Severity.ERROR,
                scope,
                "${Fmt.count(demasiados.size, "separación", "separaciones")} de más de una línea en " +
                    "blanco (la mayor, de ${demasiados.max()} saltos): entre dos párrafos va una sola",
                measure = demasiados.joinToString(", "),
            )
        }
        val trailing = Regex(" +\n").findAll(ctx.doc.text).count()
        if (trailing > 0) {
            out += Finding(
                "TEXT_PARAGRAPHS",
                Severity.ERROR,
                scope,
                "${Fmt.count(trailing, "línea acaba", "líneas acaban")} en espacio",
            )
        }
        if (ctx.doc.text != ctx.doc.text.trim()) {
            out += Finding("TEXT_PARAGRAPHS", Severity.ERROR, scope, "el cuerpo empieza o acaba con espacio en blanco")
        }
        return out
    }

    /**
     * Las cifras que el fichero ya no lleva (docs/06 §2.2) y que la app calculará al cargarlo. Se
     * imprimen siempre: es lo que sustituye a los dos campos que salieron del formato.
     */
    fun textMeasure(ctx: RuleContext): List<Finding> {
        val m = ctx.analysis.measured
        val scope = Scope.Text(ctx.doc.id)
        val out = mutableListOf<Finding>()
        out += Finding(
            "TEXT_MEASURE",
            Severity.INFO,
            scope,
            "${m.metrics.wordCount} palabras · ${m.metrics.sentenceCount} frases · " +
                "${Fmt.count(ctx.analysis.paragraphs.size, "párrafo", "párrafos")} · " +
                "INFLESZ ${Fmt.n(m.metrics.inflesz ?: 0.0, 1)} · " +
                "dificultad ${Fmt.n(m.difficulty)} (${m.difficultyFormulaId}) · léxico ${m.lexiconId}",
            measure = "${m.metrics.wordCount} palabras · dificultad ${Fmt.n(m.difficulty)}",
        )
        val range = CorpusSchema.wordRange(ctx.doc.genre)
        if (m.metrics.wordCount < CorpusSchema.MIN_WORDS) {
            out += Finding(
                "TEXT_MEASURE",
                Severity.ERROR,
                scope,
                "${m.metrics.wordCount} palabras: por debajo de ${CorpusSchema.MIN_WORDS} un texto no da para " +
                    "seis ítems y una trampa",
            )
        } else if (m.metrics.wordCount !in range) {
            out += Finding(
                "TEXT_MEASURE",
                Severity.WARNING,
                scope,
                "${m.metrics.wordCount} palabras, fuera del rango $range de ${ctx.doc.genre} (docs/06 §2.1). " +
                    "El rango es lo que hace que un bloque de línea base dure parecido entre géneros",
                measure = "${m.metrics.wordCount} ∉ $range",
            )
        }
        return out
    }

    private val ALLOWED_VARIANTS = setOf("A", "B", "C")

    private fun sha256(s: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(s.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
