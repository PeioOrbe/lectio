package app.lectio.tools.corpus

import app.lectio.core.model.QuestionType
import app.lectio.core.model.corpus.CorpusQuestion
import app.lectio.core.model.corpus.CorpusQuestionSet
import app.lectio.core.model.corpus.CorpusText
import java.nio.file.Path

/** Una comprobación. Función pura: sin estado, sin E/S y sin aleatoriedad. */
fun interface CorpusRule {
    fun check(ctx: RuleContext): List<Finding>
}

/** Todo lo que una regla puede mirar. */
class RuleContext(
    val doc: CorpusText,
    val analysis: TextAnalysis,
    val thresholds: Thresholds = Thresholds(),
    /** El nombre del fichero, para poder comprobar que coincide con el identificador. */
    val fileName: String,
) {
    /** Los ítems que puntúan, que son los seis de cada conjunto sin la trampa. */
    val scoring: List<Pair<CorpusQuestionSet, CorpusQuestion>> =
        doc.questionSets.flatMap { set -> set.questions.filterNot { it.trap }.map { set to it } }

    val traps: List<Pair<CorpusQuestionSet, CorpusQuestion>> =
        doc.questionSets.flatMap { set -> set.questions.filter { it.trap }.map { set to it } }

    val all: List<Pair<CorpusQuestionSet, CorpusQuestion>> =
        doc.questionSets.flatMap { set -> set.questions.map { set to it } }

    fun rangeOf(q: CorpusQuestion): IntRange? {
        val start = q.sourceCharStart
        val end = q.sourceCharEnd
        val usable = start != null &&
            end != null &&
            start >= 0 &&
            start < end &&
            end <= analysis.body.length
        return if (usable) start until end else null
    }

    fun correctOption(q: CorpusQuestion): String = q.options.getOrElse(q.correctIndex) { "" }
}

/** Lo que el validador encontró en un fichero, y lo que midió aunque no encontrara nada. */
data class Report(
    val validatorVersion: String,
    val file: Path,
    val textId: String,
    val findings: List<Finding>,
    val items: List<ItemMeasures>,
)

/** Las cifras de un ítem, que se imprimen disparen o no las reglas. */
data class ItemMeasures(
    val questionId: String,
    val type: QuestionType,
    val trap: Boolean,
    val weight: Double,
    val optionLengths: List<Int>,
    val correctIndex: Int,
    /** Qué proporción de las palabras de la correcta están en el tramo citado; null sin tramo. */
    val coverage: Double?,
    /** La cita literal más larga de la correcta dentro del texto, en caracteres. */
    val longestQuote: Int,
    val paragraph: Int?,
    /** Dónde acaba el tramo citado, de 0 a 1. */
    val spanEndPct: Double?,
)

object Rules {

    /**
     * Las veinte comprobaciones del catálogo (docs/06 §2.3). Dos las hace [CorpusReader] antes de
     * que exista un documento —`SCHEMA` y `TEXT_UNITS`—, y las otras dieciocho están en [ALL].
     */
    val CATALOG: Set<String> = setOf(
        "SCHEMA", "TEXT_UNITS",
        "IDS", "SET", "SET_VARIANTS", "TRAP_EVIDENCE", "TRAP_LEXICON", "TEXT_PARAGRAPHS",
        "TEXT_MEASURE", "OPTION_NONE_OF",
        "OFFSET_FORM", "OFFSET_COVERAGE", "RETENTION_THIRD", "RANGE_SPREAD",
        "RANGE_OVERLAP", "MAIN_IDEA_RANGE", "ECHO", "TEMPLATE",
        "OPTION_LENGTH", "LITERAL_QUOTE", "RETENTION_RECENCY",
    )

    val ALL: Map<String, CorpusRule> = linkedMapOf(
        "IDS" to CorpusRule(StructureRules::ids),
        "SET" to CorpusRule(StructureRules::set),
        "SET_VARIANTS" to CorpusRule(StructureRules::setVariants),
        "TRAP_EVIDENCE" to CorpusRule(TrapRules::trapEvidence),
        "TRAP_LEXICON" to CorpusRule(TrapRules::trapLexicon),
        "TEXT_PARAGRAPHS" to CorpusRule(StructureRules::textParagraphs),
        "TEXT_MEASURE" to CorpusRule(StructureRules::textMeasure),
        "OPTION_NONE_OF" to CorpusRule(TrapRules::optionNoneOf),
        "OFFSET_FORM" to CorpusRule(OffsetRules::offsetForm),
        "OFFSET_COVERAGE" to CorpusRule(OffsetRules::offsetCoverage),
        "RETENTION_THIRD" to CorpusRule(OffsetRules::retentionThird),
        "RANGE_SPREAD" to CorpusRule(OffsetRules::rangeSpread),
        "RANGE_OVERLAP" to CorpusRule(ParallelRules::rangeOverlap),
        "MAIN_IDEA_RANGE" to CorpusRule(ParallelRules::mainIdeaRange),
        "ECHO" to CorpusRule(ParallelRules::echo),
        "TEMPLATE" to CorpusRule(ParallelRules::template),
        "OPTION_LENGTH" to CorpusRule(FormRules::optionLength),
        "LITERAL_QUOTE" to CorpusRule(FormRules::literalQuote),
        "RETENTION_RECENCY" to CorpusRule(FormRules::retentionRecency),
    )

    fun validate(
        ctx: RuleContext,
        file: Path,
    ): Report = Report(
        validatorVersion = Thresholds.VALIDATOR_VERSION,
        file = file,
        textId = ctx.doc.id,
        findings = ALL.values.flatMap { it.check(ctx) },
        items = measures(ctx),
    )

    private fun measures(ctx: RuleContext): List<ItemMeasures> = ctx.all.map { (_, q) ->
        val range = ctx.rangeOf(q)
        val correct = ctx.correctOption(q)
        ItemMeasures(
            questionId = q.id,
            type = q.type,
            trap = q.trap,
            weight = if (q.trap) 0.0 else q.type.defaultWeight,
            optionLengths = q.options.map { it.length },
            correctIndex = q.correctIndex,
            coverage = range?.let { OffsetRules.coverageOf(ctx, correct, it) },
            longestQuote = Normalize.longestLiteralSubstring(correct, ctx.analysis.body),
            paragraph = range?.let { ctx.analysis.paragraphOf(it.first) },
            spanEndPct = range?.let { ctx.analysis.positionOf(it.last + 1) },
        )
    }
}
