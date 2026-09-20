package app.lectio.qgen.curated

import app.lectio.core.model.corpus.CORPUS_SCHEMA_VERSION
import app.lectio.core.model.corpus.CorpusText
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet

/**
 * Del fichero del corpus a lo que consume la app. Es la única traducción entre los dos formatos, y
 * está aquí —Kotlin puro— para que se pueda probar sin Room y sin `assets`.
 */
object CorpusMapping {

    /**
     * Los conjuntos de un texto, cada uno con **su** calidad. No la del fichero: la que sale de
     * [CuratedQuality.tierOf], que exige firma humana y que el cuerpo no haya cambiado desde que
     * se firmó. Un borrador sin firmar sale como B y entonces solo sirve para entrenar.
     */
    fun setsOf(
        text: CorpusText,
        segmentHash: String = CuratedQuality.sha256(text.text),
    ): List<GeneratedQuestionSet> = text.questionSets.map { set ->
        GeneratedQuestionSet(
            segmentHash = segmentHash,
            generatorId = CuratedGenerator.ID,
            // El fichero, no el cargador: así un conjunto guardado se sabe de una revisión atrás.
            generatorVersion = "${text.schemaVersion}.${text.revision}",
            qualityTier = CuratedQuality.tierOf(set, text.text),
            language = text.language,
            variant = set.variant,
            questions = set.questions.map { q ->
                GeneratedQuestion(
                    type = q.type,
                    stem = q.stem,
                    options = q.options,
                    correctIndex = q.correctIndex,
                    sourceCharStart = q.sourceCharStart,
                    sourceCharEnd = q.sourceCharEnd,
                    isTrap = q.trap,
                )
            },
        )
    }

    /**
     * Lo que hay que enseñar y por qué un conjunto firmado no llega a A. Vacía cuando todo está en
     * orden o cuando nada está firmado, que es un borrador y no un problema.
     */
    fun demotionsOf(text: CorpusText): List<String> =
        text.questionSets.mapNotNull { CuratedQuality.demotionReason(it, text.text) }

    /**
     * Por qué este fichero **no se carga entero**, o `null` si se carga. No es lo mismo que bajar
     * de calidad: aquí el fichero está mal, no solo sin revisar.
     *
     * Dos motivos, los dos del esquema de docs/06 §2.2:
     *
     *  1. Una versión mayor del esquema se rechaza entera en vez de leerse a medias. Leer a medias
     *     significaría ignorar campos que la versión nueva añadió porque hacían falta.
     *  2. Un ítem con `answerableWithoutText` a cierto es un ítem **descartado por el filtro 1**:
     *     se pudo responder con el texto tapado. Cargarlo sería medir conocimiento previo y
     *     llamarlo comprensión lectora.
     */
    fun rejectionOf(text: CorpusText): String? {
        val leaked = text.questionSets
            .flatMap { it.questions }
            .filter { it.answerableWithoutText }

        return when {
            text.schemaVersion > CORPUS_SCHEMA_VERSION ->
                "el fichero usa el esquema ${text.schemaVersion} y esta app lee hasta el $CORPUS_SCHEMA_VERSION"

            leaked.isNotEmpty() ->
                "${leaked.size} ítem(s) se respondieron con el texto tapado, y el primero es ${leaked.first().id}"

            else -> null
        }
    }
}
