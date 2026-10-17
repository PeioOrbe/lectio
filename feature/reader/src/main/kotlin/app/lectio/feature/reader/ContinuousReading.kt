package app.lectio.feature.reader

import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.finishedChunk
import app.lectio.core.ui.text.toLabel
import app.lectio.domain.BookContext
import app.lectio.domain.BookPlace
import app.lectio.domain.BookQuizOffer
import app.lectio.domain.RecordBlock
import app.lectio.domain.RemoteModelAccess
import app.lectio.engine.adaptive.LevelDefinition

/**
 * Qué sigue al cerrar un trozo leyendo de corrido (fase 9). Lo decide `FreeSession.advance` con la ficha
 * del texto leída **después** de cerrar la sesión del trozo, cuando ese trozo ya cuenta como leído.
 */
internal sealed interface ContinuousStep {
    /** Queda un trozo sin leer detrás: [segmentId] se lee ahora, en una sesión nueva y sin navegar. */
    data class Next(val segmentId: String) : ContinuousStep

    /**
     * El final del libro: detrás no queda ningún trozo sin leer. [chunksLeft] son los que quedan sin leer
     * **antes** —de corrido no se vuelve al principio—, y solo sin ninguno está el libro terminado (H13).
     */
    data class BookEnd(val chunksLeft: Int) : ContinuousStep {
        val bookFinished: Boolean get() = chunksLeft == 0
    }

    /**
     * No se sabe qué sigue: la ficha no se pudo leer, o el trozo ya no es de este texto. La tanda termina
     * como si se hubiera parado, en el lugar al que se llegó; «Seguir leyendo» vuelve a preguntar.
     */
    data object Unavailable : ContinuousStep
}

/**
 * El último capítulo que una tanda dejó leído entero (fase 11, G633), con la oferta de su cuestionario tal como
 * está ahora: lo que `FreeSession.lastFinishedChapterOffer` encuentra y [ContinuousReading.withChapterQuiz]
 * decide si se ofrece.
 */
internal data class FinishedChapter(
    /** El segmento CHAPTER. */
    val segmentId: String,
    /** Su título tal como vino; vacío en uno sin título. */
    val label: String,
    /** La oferta de su cuestionario (`ObserveBookQuizOffer` con el capítulo); null si no se pudo leer. */
    val offer: BookQuizOffer?,
)

/**
 * Lo que el lector decide sobre la lectura de corrido (fase 9), en funciones puras como [ReaderProgram] y
 * [ReaderChunks]: `FreeSession` y `ReaderViewModel` solo les pasan lo que ya saben.
 *
 * De corrido se lee **un libro propio de principio a fin sin decidir cuánto**: al acabar un trozo empieza
 * el siguiente sin navegar, sin resumen y sin preguntas, cada uno en su sesión —la sesión es la unidad de
 * medida y el trozo la del libro (docs/03 §2.3)—. La **tanda** es lo leído sin parar, y solo existe para
 * el resumen que se enseña al parar o al llegar al final: [summary], con el cuestionario del libro
 * ([withBookQuiz]) y el del último capítulo terminado ([withChapterQuiz], fase 11).
 */
internal object ContinuousReading {
    private const val DONE_PERCENT = 100

    /**
     * Si una lectura va de corrido: se pidió, no es del programa ([level] null: su cierre va al
     * cuestionario, docs/07 §6) y el texto es propio. Un texto curado nunca, porque su primera lectura gasta
     * variantes que solo sirven como medida (docs/06 §2.5, CLAUDE.md regla 8): se lee trozo a trozo, con sus
     * preguntas. Un paso de una sesión con plan no llega aquí: lo lee `StepSession`.
     */
    fun applies(
        requested: Boolean,
        level: LevelDefinition?,
        text: TextRecord,
    ): Boolean = requested && level == null && !text.isCurated

    /**
     * El título que la cuenta atrás de corrido enseña en grande: el del capítulo que el trozo abre, solo si
     * se empieza por su primera palabra ([openingWord] 0) y el capítulo tiene título. Retomar a mitad de
     * trozo, o un trozo a mitad de capítulo, no abre nada; y un capítulo sin título no se nombra.
     */
    fun chapterCard(
        book: BookContext?,
        openingWord: Int,
    ): String? = book
        ?.takeIf { openingWord == 0 && it.firstChunkOfChapter }
        ?.chapterLabel
        ?.takeIf { it.isNotBlank() }

    /**
     * El resumen de la tanda sobre [sessions], las que cerró, la parada incluida y también las que un ajuste
     * congelado cerró a mitad (G12): todas presentaron palabras de esta tanda. El WPM real sale de las sumas
     * de palabras y de tiempo activo, no de promediar los de cada trozo, y va siempre con «sin medir» al
     * lado en la pantalla (regla 2). Sin palabras o sin tiempo activo —se paró en la cuenta atrás— no hay
     * WPM: null y no 0, que se leería como una medida (docs/00 P1). Los trozos terminados son las sesiones
     * que dejaron el suyo leído (`finishedChunk`).
     *
     * [place] es el lugar al que se llegó, y su etiqueta dice «terminado» **solo si [bookFinished]**: el
     * último trozo con alguno anterior sin leer da `finished` y 100 % en `BookContext.placeAt`, y eso es
     * falso (H13). Sin terminar, el porcentaje se queda en 99 como mucho: `BookPlace.percent` llega a 100
     * solo cuando no queda nada. [chunksLeft] se cuenta solo al llegar al final ([reachedBookEnd]).
     */
    @Suppress("LongParameterList") // lo que se sumó y dónde quedó, cada cosa con su nombre
    fun summary(
        textId: String,
        sessions: List<SessionRecord>,
        place: BookPlace?,
        bookFinished: Boolean,
        reachedBookEnd: Boolean = false,
        chunksLeft: Int = 0,
    ): SittingSummary {
        val words = sessions.sumOf { it.wordsPresented }
        val millis = sessions.sumOf { it.activeMillis }
        val atEnd = reachedBookEnd || bookFinished
        return SittingSummary(
            textId = textId,
            wordsPresented = words,
            activeMillis = millis,
            achievedWpm = if (words == 0 || millis <= 0L) {
                null
            } else {
                RecordBlock.wpm(words, millis * RecordBlock.NANOS_PER_MILLI)
            },
            chunksFinished = sessions.count { it.finishedChunk },
            place = place?.let { labelOf(it, bookFinished) },
            bookFinished = bookFinished,
            reachedBookEnd = atEnd,
            chunksLeft = if (atEnd && !bookFinished) chunksLeft.coerceAtLeast(0) else 0,
        )
    }

    /**
     * El resumen con la oferta del cuestionario del libro, con **la misma regla que la tarjeta de la ficha**
     * (fase 9, arreglos 13 y C16): el botón si la ficha la enseñaría ([BookQuizOffer.visible]); si no, en un
     * texto que puede ir al modelo del PC y con la función apagada, la línea que dice que está apagada en
     * Ajustes; y en uno que no va al PC —curado, reservado, quitado—, nada. Ofrecer el botón con la función
     * apagada y ninguna pregunta llevaría a un cuestionario que no puede existir (H10).
     *
     * Sin oferta —la consulta falló— el resumen se queda como estaba: sin botón y sin línea.
     */
    fun withBookQuiz(
        summary: SittingSummary,
        offer: BookQuizOffer?,
    ): SittingSummary = when {
        offer == null -> summary
        offer.visible -> summary.copy(offerBookQuiz = true, bookQuizTurnedOff = false)
        offer.textEligible && offer.generation.access == RemoteModelAccess.OFF ->
            summary.copy(offerBookQuiz = false, bookQuizTurnedOff = true)
        else -> summary.copy(offerBookQuiz = false, bookQuizTurnedOff = false)
    }

    /**
     * El resumen con el cuestionario del último capítulo que la tanda dejó leído entero ([finished], G609 y
     * G633), **solo si sus preguntas están listas** (G632): con una oferta y sin motivo para no empezar
     * (`unavailable == null`: hay preguntas del capítulo, o uno empezado que retomar). Nunca con
     * [BookQuizOffer.visible], que es cierto con la función encendida aunque no haya ninguna, y nunca con una
     * oferta que no llegó: null es que la consulta falló o que el texto ya no está, no que esté listo.
     *
     * Sin capítulo terminado, sin oferta o sin preguntas listas, el resumen se queda como estaba: lo más
     * frecuente al terminar un capítulo es que sus preguntas esperen todavía al modelo del PC, y no se dice
     * nada, porque el índice del lector en páginas las ofrece cuando lleguen.
     */
    fun withChapterQuiz(
        summary: SittingSummary,
        finished: FinishedChapter?,
    ): SittingSummary {
        val offer = finished?.offer
        // `offer != null` y no `offer?.unavailable == null`: una oferta que no llegó no está lista
        return if (finished == null || offer == null || offer.unavailable != null) {
            summary
        } else {
            summary.copy(
                chapterQuiz = SittingChapterQuiz(
                    chapterSegmentId = finished.segmentId,
                    label = finished.label.trim(),
                    // con uno empezado, «Empezar» lo retoma con las suyas, que la oferta no cuenta: sin número
                    questions = if (offer.openQuiz != null) 0 else offer.quizSize.coerceAtLeast(0),
                ),
            )
        }
    }

    /** La etiqueta del lugar con el final del libro que dicen los trozos, no la última palabra (H13). */
    private fun labelOf(
        place: BookPlace,
        bookFinished: Boolean,
    ) = place.toLabel().copy(
        finished = bookFinished,
        percent = if (bookFinished) DONE_PERCENT else place.percent.coerceAtMost(DONE_PERCENT - 1),
    )
}
