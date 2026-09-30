package app.lectio.feature.library

import app.lectio.domain.BookGeneration
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.RemoteModelAccess
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * La tarjeta «Preguntas del libro» de la ficha (fase 9): cuándo sale, qué dice que falta y a qué espera, y
 * a dónde lleva su botón. Las reglas de fondo —si se ofrece, si lo pendiente espera a tu PC, por qué no hay
 * preguntas— son las de `BookQuizOffer`, y aquí se comprueba que la tarjeta las dice sin contradecirlas
 * (P1): nunca «falta procesar en tu PC» cuando lo que falta está en Ajustes.
 */
class BookQuizCardTest : StringSpec({

    "apagada, sin preguntas ni cuestionarios de antes, no hay tarjeta" {
        offer(BookGeneration.idle(RemoteModelAccess.OFF)).toCard().shouldBeNull()
    }

    "un texto del corpus o reservado no tiene tarjeta, aunque la función esté encendida y haya preguntas" {
        // «todavía ninguna» para siempre, que es lo que diría: esos textos no van al modelo del PC
        offer().copy(textEligible = false, eligible = 4, quizSize = 4).toCard().shouldBeNull()
    }

    "encendida sale aunque no haya nada todavía, y el botón no lleva a ninguna parte sin preguntas" {
        val card = offer().toCard().shouldNotBeNull()

        card.enabled shouldBe true
        card.ready shouldBe 0
        card.canOpen shouldBe false
    }

    "apagada con preguntas de antes sale, dice que está apagada y deja responderlas" {
        val withQuestions = offer(BookGeneration.idle(RemoteModelAccess.OFF)).copy(eligible = 5, quizSize = 5)
        val card = withQuestions.toCard().shouldNotBeNull()

        card.enabled shouldBe false
        card.ready shouldBe 5
        card.canOpen shouldBe true
        withClue("apagada no falta nada en Ajustes que decir aparte: lo dice la línea de apagado") {
            card.settingsProblem.shouldBeNull()
        }
    }

    "lo pendiente se cuenta cuando espera a tu PC, con el aviso de que la última vez no se pudo conectar" {
        val waiting = pending(RemoteModelAccess.READY, chunks = 3, chapters = 1, book = true, reached = false)
        val card = offer(waiting).copy(eligible = 2, quizSize = 2).toCard().shouldNotBeNull()

        card.chunksPending shouldBe 3
        card.chaptersPending shouldBe 1
        card.bookPending shouldBe true
        card.unreachable shouldBe true
        card.settingsProblem.shouldBeNull()
    }

    "lo pendiente que espera a Ajustes no se cuenta como si esperara a tu PC: se dice qué falta en Ajustes" {
        val waiting = pending(RemoteModelAccess.NOT_CONFIRMED, chunks = 3, chapters = 1, book = true, reached = false)
        val card = offer(waiting).toCard().shouldNotBeNull()

        withClue("«faltan 3 trozos por procesar en tu PC» sería falso: no se le envía nada") {
            card.chunksPending shouldBe 0
            card.chaptersPending shouldBe 0
            card.bookPending shouldBe false
            card.unreachable shouldBe false
        }
        card.settingsProblem shouldBe R.string.library_book_quiz_not_confirmed
    }

    "encendida y sin poder enviar, la línea de Ajustes dice qué falta según el acceso" {
        fun problemWith(access: RemoteModelAccess): Int? {
            val withQuestions = offer(BookGeneration.idle(access)).copy(eligible = 1, quizSize = 1)
            return withQuestions.toCard().shouldNotBeNull().settingsProblem
        }

        problemWith(RemoteModelAccess.NO_SERVER) shouldBe R.string.library_book_quiz_no_server
        problemWith(RemoteModelAccess.CLEARTEXT_REFUSED) shouldBe R.string.library_book_quiz_cleartext
        problemWith(RemoteModelAccess.NOT_CONFIRMED) shouldBe R.string.library_book_quiz_not_confirmed
        problemWith(RemoteModelAccess.READY).shouldBeNull()
        problemWith(RemoteModelAccess.OFF).shouldBeNull()
    }

    "sin preguntas, por qué, cuando no lo dice otra línea de la tarjeta" {
        withClue("nada en la cola y ningún intento: de este libro no se ha enviado nada") {
            offer().toCard()?.emptyReason shouldBe R.string.library_book_quiz_not_sent
        }
        withClue("el PC lo procesó todo y no dejó ninguna utilizable") {
            offer(pending(RemoteModelAccess.READY, reached = true)).toCard()?.emptyReason shouldBe
                R.string.library_book_quiz_no_questions
        }
        withClue("ningún trozo leído entero") {
            offer().copy(chunksRead = 0).toCard()?.emptyReason shouldBe R.string.library_book_quiz_nothing_read
        }
        withClue("esperando a tu PC lo dicen las líneas de lo pendiente") {
            offer(pending(RemoteModelAccess.READY, chunks = 2)).toCard()?.emptyReason.shouldBeNull()
        }
        withClue("con los ajustes sin dejar enviar lo dice la línea de Ajustes") {
            offer(BookGeneration.idle(RemoteModelAccess.NO_SERVER)).toCard()?.emptyReason.shouldBeNull()
        }
        withClue("con preguntas listas no hay nada que explicar") {
            offer().copy(eligible = 3, quizSize = 3).toCard()?.emptyReason.shouldBeNull()
        }
    }

    "uno empezado y sin entregar se retoma: el botón lo dice y lleva a él aunque no haya preguntas nuevas" {
        val card = offer().copy(openQuiz = quiz("abierto")).toCard().shouldNotBeNull()

        card.resume shouldBe true
        card.canOpen shouldBe true
        card.action shouldBe R.string.library_book_quiz_resume
        card.emptyReason.shouldBeNull()
    }

    "el botón dice sobre qué se responde: el libro entero terminado, lo leído si no" {
        val reading = offer().copy(eligible = 4, quizSize = 4)
        val finished = reading.copy(chunksRead = 10, bookFinished = true)

        reading.toCard()?.action shouldBe R.string.library_book_quiz_answer_read
        finished.toCard()?.action shouldBe R.string.library_book_quiz_answer_book
        withClue("seguir el empezado manda sobre los dos") {
            finished.copy(openQuiz = quiz("abierto")).toCard()?.action shouldBe R.string.library_book_quiz_resume
        }
    }

    "el último entregado se da en recuento, y apagada sin preguntas basta para que la tarjeta salga" {
        val delivered = quiz("hecho", completedAt = Instant.parse("2026-09-29T10:00:00Z"))
        val off = offer(BookGeneration.idle(RemoteModelAccess.OFF))
            .copy(lastCompleted = BookQuizSummary(delivered, asked = 15, correct = 11))
        val card = off.toCard().shouldNotBeNull()

        card.last shouldBe BookQuizTallyUi(correct = 11, asked = 15)
        card.canOpen shouldBe false
    }

    "la nota de los topes sale cuando un cuestionario tendría menos preguntas de las que hay listas" {
        fun noteWith(
            eligible: Int,
            quizSize: Int,
        ) = offer().copy(eligible = eligible, quizSize = quizSize).toCard().shouldNotBeNull().showsPickNote

        withClue("más de 15 listas: el cuestionario elige 15") { noteWith(eligible = 40, quizSize = 15) shouldBe true }
        withClue("los topes de capítulo y de libro dejan menos") { noteWith(eligible = 10, quizSize = 4) shouldBe true }
        withClue("entran todas") { noteWith(eligible = 6, quizSize = 6) shouldBe false }
        withClue("ninguna lista") { noteWith(eligible = 0, quizSize = 0) shouldBe false }
    }
})
