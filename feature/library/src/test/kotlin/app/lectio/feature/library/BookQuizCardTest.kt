package app.lectio.feature.library

import app.lectio.domain.BookGeneration
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.QueueProblem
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
 * (P1): nunca «falta procesar en tu PC» cuando lo que falta está en Ajustes, en el PC o en el móvil.
 */
class BookQuizCardTest : StringSpec({

    "apagada, sin preguntas ni cuestionarios de antes, no hay tarjeta" {
        offer(BookGeneration.idle(RemoteModelAccess.OFF)).toCard(MODEL).shouldBeNull()
    }

    "un texto del corpus o reservado no tiene tarjeta, aunque la función esté encendida y haya preguntas" {
        // «todavía ninguna» para siempre, que es lo que diría: esos textos no van al modelo del PC
        offer().copy(textEligible = false, eligible = 4, quizSize = 4).toCard(MODEL).shouldBeNull()
    }

    "encendida sale aunque no haya nada todavía, y el botón no lleva a ninguna parte sin preguntas" {
        val card = offer().toCard(MODEL).shouldNotBeNull()

        card.enabled shouldBe true
        card.ready shouldBe 0
        card.canOpen shouldBe false
    }

    "apagada con preguntas de antes sale, dice que está apagada y deja responderlas" {
        val withQuestions = offer(BookGeneration.idle(RemoteModelAccess.OFF)).copy(eligible = 5, quizSize = 5)
        val card = withQuestions.toCard(MODEL).shouldNotBeNull()

        card.enabled shouldBe false
        card.ready shouldBe 5
        card.canOpen shouldBe true
        withClue("apagada no falta nada en Ajustes que decir aparte: lo dice la línea de apagado") {
            card.settingsProblem.shouldBeNull()
        }
    }

    "lo pendiente se cuenta cuando espera a tu PC, con el aviso de que la última vez no se pudo conectar" {
        val waiting = pending(
            RemoteModelAccess.READY,
            chunks = 3,
            chapters = 1,
            book = true,
            problem = QueueProblem.UNREACHABLE,
        )
        val card = offer(waiting).copy(eligible = 2, quizSize = 2).toCard(MODEL).shouldNotBeNull()

        card.chunksPending shouldBe 3
        card.chaptersPending shouldBe 1
        card.bookPending shouldBe true
        card.lastAttempt shouldBe R.string.library_book_quiz_unreachable
        card.settingsProblem.shouldBeNull()
    }

    "un error del PC no se dice como que no se pudo conectar: el PC contestó, y se vuelve a intentar solo" {
        // R1: un 5xx o un plazo de lectura agotado después de conectar llegaron al PC
        val card = offer(pending(RemoteModelAccess.READY, chunks = 2, problem = QueueProblem.SERVER_ERROR))
            .toCard(MODEL)
            .shouldNotBeNull()

        card.chunksPending shouldBe 2
        card.lastAttempt shouldBe R.string.library_book_quiz_server_error
    }

    "lo pendiente que espera a Ajustes no se cuenta como si esperara a tu PC: se dice qué falta en Ajustes" {
        val waiting = pending(
            RemoteModelAccess.NOT_CONFIRMED,
            chunks = 3,
            chapters = 1,
            book = true,
            problem = QueueProblem.UNREACHABLE,
        )
        val card = offer(waiting).toCard(MODEL).shouldNotBeNull()

        withClue("«faltan 3 trozos por procesar en tu PC» sería falso: no se le envía nada") {
            card.chunksPending shouldBe 0
            card.chaptersPending shouldBe 0
            card.bookPending shouldBe false
            card.lastAttempt.shouldBeNull()
        }
        card.settingsProblem shouldBe R.string.library_book_quiz_not_confirmed
    }

    "con el modelo sin descargar, lo pendiente no espera a tu PC: se dice qué modelo falta, el de Ajustes" {
        // R1: antes decía «falta 1 trozo por procesar en tu PC», y la cola no iba a traerlo sin un ollama pull
        val stuck = pending(RemoteModelAccess.READY, chunks = 1, problem = QueueProblem.MODEL_MISSING)
        val card = offer(stuck).toCard("llama3.1:8b").shouldNotBeNull()

        withClue("ni lo pendiente ni el último intento se dicen como espera a tu PC") {
            card.chunksPending shouldBe 0
            card.lastAttempt.shouldBeNull()
        }
        card.missingModel shouldBe "llama3.1:8b"
        card.serverIncompatible shouldBe false
        withClue("la línea del modelo lo explica: no hay otra razón que añadir") { card.emptyReason.shouldBeNull() }

        withClue("con preguntas listas se dice igual: lo pendiente no va a llegar solo") {
            offer(stuck).copy(eligible = 3, quizSize = 3).toCard(MODEL).shouldNotBeNull().missingModel shouldBe MODEL
        }
    }

    "una dirección que no responde como Ollama tampoco espera a tu PC: se dice, y no el modelo" {
        val stuck = pending(RemoteModelAccess.READY, chunks = 2, problem = QueueProblem.SERVER_INCOMPATIBLE)
        val card = offer(stuck).toCard(MODEL).shouldNotBeNull()

        card.chunksPending shouldBe 0
        card.serverIncompatible shouldBe true
        card.missingModel.shouldBeNull()
        card.emptyReason.shouldBeNull()
    }

    "sin el texto en el móvil, sus trozos no esperan a tu PC: se dice que hay que volver a importarlo" {
        // R1 y el hallazgo 14: tras restaurar solo el volcado, esas filas esperan al texto, para siempre
        val card = offer(pending(RemoteModelAccess.READY, withoutBody = 2)).toCard(MODEL).shouldNotBeNull()

        card.chunksPending shouldBe 0
        card.bodyMissing shouldBe true
        card.emptyReason.shouldBeNull()
    }

    "lo del modelo, la dirección y el texto que falta espera a Ajustes antes: con ellos sin dejar enviar no sale" {
        // el orden de BookQuizUnavailable: lo primero que hay que arreglar es lo que se dice
        val blocked = pending(
            RemoteModelAccess.NO_SERVER,
            chunks = 1,
            problem = QueueProblem.MODEL_MISSING,
            withoutBody = 1,
        )
        val card = offer(blocked).toCard(MODEL).shouldNotBeNull()

        card.missingModel.shouldBeNull()
        card.bodyMissing shouldBe false
        card.settingsProblem shouldBe R.string.library_book_quiz_no_server
    }

    "encendida y sin poder enviar, la línea de Ajustes dice qué falta según el acceso" {
        fun problemWith(access: RemoteModelAccess): Int? {
            val withQuestions = offer(BookGeneration.idle(access)).copy(eligible = 1, quizSize = 1)
            return withQuestions.toCard(MODEL).shouldNotBeNull().settingsProblem
        }

        problemWith(RemoteModelAccess.NO_SERVER) shouldBe R.string.library_book_quiz_no_server
        problemWith(RemoteModelAccess.CLEARTEXT_REFUSED) shouldBe R.string.library_book_quiz_cleartext
        problemWith(RemoteModelAccess.NOT_CONFIRMED) shouldBe R.string.library_book_quiz_not_confirmed
        problemWith(RemoteModelAccess.READY).shouldBeNull()
        problemWith(RemoteModelAccess.OFF).shouldBeNull()
    }

    "sin preguntas, por qué, cuando no lo dice otra línea de la tarjeta" {
        withClue("nada en la cola y ningún intento: de este libro no se ha enviado nada") {
            offer().toCard(MODEL)?.emptyReason shouldBe R.string.library_book_quiz_not_sent
        }
        withClue("el PC lo procesó todo y no dejó ninguna utilizable") {
            offer(pending(RemoteModelAccess.READY, attempted = true)).toCard(MODEL)?.emptyReason shouldBe
                R.string.library_book_quiz_no_questions
        }
        withClue("el móvil cerró sin enviar lo que no cabía: «tu PC procesó lo leído» sería falso (R1)") {
            offer(pending(RemoteModelAccess.READY, problem = QueueProblem.NOT_SENDABLE)).toCard(MODEL)
                ?.emptyReason shouldBe R.string.library_book_quiz_not_sendable
        }
        withClue("ningún trozo leído entero") {
            offer().copy(chunksRead = 0).toCard(MODEL)?.emptyReason shouldBe R.string.library_book_quiz_nothing_read
        }
        withClue("esperando a tu PC lo dicen las líneas de lo pendiente") {
            offer(pending(RemoteModelAccess.READY, chunks = 2)).toCard(MODEL)?.emptyReason.shouldBeNull()
        }
        withClue("con los ajustes sin dejar enviar lo dice la línea de Ajustes") {
            offer(BookGeneration.idle(RemoteModelAccess.NO_SERVER)).toCard(MODEL)?.emptyReason.shouldBeNull()
        }
        withClue("con preguntas listas no hay nada que explicar") {
            offer().copy(eligible = 3, quizSize = 3).toCard(MODEL)?.emptyReason.shouldBeNull()
        }
    }

    "cada motivo sin preguntas de una tarjeta que sale tiene su frase en alguna línea de la tarjeta" {
        // P1: un motivo que la tarjeta callara dejaría «todavía no hay ninguna pregunta lista» sin explicar
        val cases = listOf(
            offer(),
            offer(pending(RemoteModelAccess.READY, attempted = true)),
            offer(pending(RemoteModelAccess.READY, problem = QueueProblem.NOT_SENDABLE)),
            offer(pending(RemoteModelAccess.READY, chunks = 1)),
            offer(pending(RemoteModelAccess.READY, chunks = 1, problem = QueueProblem.MODEL_MISSING)),
            offer(pending(RemoteModelAccess.READY, chunks = 1, problem = QueueProblem.SERVER_INCOMPATIBLE)),
            offer(pending(RemoteModelAccess.READY, withoutBody = 1)),
            offer(BookGeneration.idle(RemoteModelAccess.NOT_CONFIRMED)),
            offer(BookGeneration.idle(RemoteModelAccess.OFF)).copy(lastCompleted = delivered()),
            offer().copy(chunksRead = 0),
        )
        cases.forEach { case ->
            val reason = case.unavailable.shouldNotBeNull()
            val card = case.toCard(MODEL).shouldNotBeNull()
            withClue("$reason") {
                val said = when (reason) {
                    BookQuizUnavailable.WAITING_FOR_PC -> card.chunksPending > 0 || card.chaptersPending > 0
                    BookQuizUnavailable.MODEL_MISSING -> card.missingModel != null
                    BookQuizUnavailable.SERVER_INCOMPATIBLE -> card.serverIncompatible
                    BookQuizUnavailable.CONTENT_MISSING -> card.bodyMissing
                    BookQuizUnavailable.NEEDS_SETTINGS -> card.settingsProblem != null
                    BookQuizUnavailable.DISABLED -> !card.enabled
                    else -> card.emptyReason != null
                }
                said shouldBe true
            }
        }
    }

    "uno empezado y sin entregar se retoma: el botón lo dice y lleva a él aunque no haya preguntas nuevas" {
        val card = offer().copy(openQuiz = quiz("abierto")).toCard(MODEL).shouldNotBeNull()

        card.resume shouldBe true
        card.canOpen shouldBe true
        card.action shouldBe R.string.library_book_quiz_resume
        card.emptyReason.shouldBeNull()
    }

    "el botón dice sobre qué se responde: el libro entero terminado, lo leído si no" {
        val reading = offer().copy(eligible = 4, quizSize = 4)
        val finished = reading.copy(chunksRead = 10, bookFinished = true)

        reading.toCard(MODEL)?.action shouldBe R.string.library_book_quiz_answer_read
        finished.toCard(MODEL)?.action shouldBe R.string.library_book_quiz_answer_book
        withClue("seguir el empezado manda sobre los dos") {
            finished.copy(openQuiz = quiz("abierto")).toCard(MODEL)?.action shouldBe R.string.library_book_quiz_resume
        }
    }

    "el último entregado se da en recuento, y apagada sin preguntas basta para que la tarjeta salga" {
        val off = offer(BookGeneration.idle(RemoteModelAccess.OFF)).copy(lastCompleted = delivered())
        val card = off.toCard(MODEL).shouldNotBeNull()

        card.last shouldBe BookQuizTallyUi(correct = 11, asked = 15)
        card.canOpen shouldBe false
    }

    "la nota de los topes sale cuando un cuestionario tendría menos preguntas de las que hay listas" {
        fun noteWith(
            eligible: Int,
            quizSize: Int,
        ) = offer().copy(eligible = eligible, quizSize = quizSize).toCard(MODEL).shouldNotBeNull().showsPickNote

        withClue("más de 15 listas: el cuestionario elige 15") { noteWith(eligible = 40, quizSize = 15) shouldBe true }
        withClue("los topes de capítulo y de libro dejan menos") { noteWith(eligible = 10, quizSize = 4) shouldBe true }
        withClue("entran todas") { noteWith(eligible = 6, quizSize = 6) shouldBe false }
        withClue("ninguna lista") { noteWith(eligible = 0, quizSize = 0) shouldBe false }
    }

    "con uno empezado no sale la nota de los topes: el botón lo retoma, y la cifra no la daría ningún toque" {
        // R6: 8 preguntas en el empezado, 20 listas ahora; «un cuestionario empezado ahora tendría 15» es falso
        val card = offer().copy(eligible = 20, quizSize = 15, openQuiz = quiz("abierto"))
            .toCard(MODEL)
            .shouldNotBeNull()

        card.action shouldBe R.string.library_book_quiz_resume
        card.showsPickNote shouldBe false
    }
})

/** El último cuestionario entregado del texto: 11 de 15. */
private fun delivered() = BookQuizSummary(
    quiz("hecho", completedAt = Instant.parse("2026-09-29T10:00:00Z")),
    asked = 15,
    correct = 11,
)
