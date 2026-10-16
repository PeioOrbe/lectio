package app.lectio.domain

import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import java.time.Instant

/**
 * Qué fila de la cola puede salir hacia el PC (`SummaryConsent.sendable`, docs/10 §147 y docs/09 G467):
 * encender la función —o volver a encenderla— no envía los libros leídos antes y no tocados después. Una
 * fila encolada antes de confirmar el aviso se queda en la cola y solo sale si se vuelve a leer su libro.
 */
class SummaryConsentTest : StringSpec({

    val accepted = SummaryBook.ACCEPTED_AT
    val before = accepted.minusSeconds(3_600)
    val after = accepted.plusSeconds(3_600)

    fun rowEnqueuedAt(at: Instant) = SummaryBook.row(CHUNK, 0).copy(enqueuedAt = at)

    "sin instante de confirmación todo se puede enviar: lo que ya estaba en la cola sigue su curso" {
        SummaryConsent.sendable(rowEnqueuedAt(before), lastReadAt = null, acceptedAt = null).shouldBeTrue()
        SummaryConsent.sendable(rowEnqueuedAt(before), lastReadAt = before, acceptedAt = null).shouldBeTrue()
    }

    "encolada antes del instante y el libro no leído desde entonces: no sale" {
        withClue("sin ninguna lectura") {
            SummaryConsent.sendable(rowEnqueuedAt(before), lastReadAt = null, acceptedAt = accepted).shouldBeFalse()
        }
        withClue("leído por última vez antes de confirmar") {
            SummaryConsent.sendable(rowEnqueuedAt(before), lastReadAt = before, acceptedAt = accepted)
                .shouldBeFalse()
            SummaryConsent.sendable(rowEnqueuedAt(before), lastReadAt = accepted.minusMillis(1), acceptedAt = accepted)
                .shouldBeFalse()
        }
    }

    "encolada antes del instante y el libro leído desde entonces: sale" {
        SummaryConsent.sendable(rowEnqueuedAt(before), lastReadAt = after, acceptedAt = accepted).shouldBeTrue()
    }

    "encolada después del instante: sale aunque el libro no se haya tocado (R3: capítulos y libro)" {
        SummaryConsent.sendable(rowEnqueuedAt(after), lastReadAt = null, acceptedAt = accepted).shouldBeTrue()
        listOf(CHAPTER, BOOK).forEach { level ->
            withClue("$level") {
                val promoted = SummaryBook.row(level, 0).copy(enqueuedAt = after)
                SummaryConsent.sendable(promoted, lastReadAt = before, acceptedAt = accepted).shouldBeTrue()
            }
        }
    }

    "los bordes con igualdad cuentan como «desde», igual que enqueueTouchedSince" {
        withClue("encolada justo en el instante") {
            SummaryConsent.sendable(rowEnqueuedAt(accepted), lastReadAt = null, acceptedAt = accepted)
                .shouldBeTrue()
        }
        withClue("leída justo en el instante") {
            SummaryConsent.sendable(rowEnqueuedAt(before), lastReadAt = accepted, acceptedAt = accepted)
                .shouldBeTrue()
        }
        withClue("un milisegundo antes ya no") {
            SummaryConsent.sendable(rowEnqueuedAt(accepted.minusMillis(1)), lastReadAt = null, acceptedAt = accepted)
                .shouldBeFalse()
        }
    }
})
