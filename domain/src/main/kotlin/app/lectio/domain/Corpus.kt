package app.lectio.domain

import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.TextRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.core.model.finishedChunk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/*
 * La pestaña «Corpus» de la biblioteca (fase 11, capa E, G647) y las reservas que la biblioteca no deja
 * leer (G668): los textos con los que se mide, cada uno con su estado y la comprensión de su primera lectura.
 */

/** Para qué está reservado un texto que no se lee desde la biblioteca (G668). */
enum class ReadingReservation {
    /** La línea base: se lee al hacerla, desde Perfil. */
    BASELINE,

    /** La prueba de transferencia: se lee cuando toca esa prueba. */
    TRANSFER,

    /** Un curado sin reserva conocida: una fila anterior a la v5, o un valor que este código no entiende. */
    UNKNOWN,
}

/**
 * G668. Para qué está reservado un texto que no se lee desde la biblioteca, o null si se lee.
 *
 * **Solo se reserva un curado**: un texto propio lleva [ImportProvenance.UNKNOWN] porque nadie escribe
 * `reservedFor` al importarlo (el valor por defecto de [TextRecord.reservedFor]) y no está reservado;
 * contarlo como tal dejaría toda la biblioteca sin leer. Un curado con [ImportProvenance.UNKNOWN] —una fila
 * anterior a la v5— o con cualquier valor que no sea una reserva conocida ni
 * [ImportProvenance.NO_RESERVATION] cuenta como reservado, que es lo prudente: leer un reservado de la
 * línea base lo gasta para siempre.
 *
 * Es una regla distinta de `trainable` a propósito: aquella decide con qué entrena un plan y da por
 * entrenable lo desconocido; esta, qué se puede abrir desde la biblioteca, y en el caso que no debería
 * existir es más estricta.
 */
val TextRecord.readingReservation: ReadingReservation?
    get() = when {
        !isCurated -> null
        reservedFor == ImportProvenance.NO_RESERVATION -> null
        reservedFor == CorpusReservation.BASELINE.name -> ReadingReservation.BASELINE
        reservedFor == CorpusReservation.TRANSFER.name -> ReadingReservation.TRANSFER
        else -> ReadingReservation.UNKNOWN
    }

/** El estado de un texto del corpus en su fila (G647). */
enum class CorpusState { UNREAD, STARTED, READ }

/**
 * Una fila de «Corpus» (G647). [state]: leído con su trozo leído ([LibraryEntry.finished]), empezado con
 * alguna lectura ([LibraryEntry.lastReadAt]), sin leer el resto. [reservation], la de
 * [TextRecord.readingReservation]: con ella, la fila no ofrece «Medir».
 */
data class CorpusEntry(
    val text: TextRecord,
    val state: CorpusState,
    val reservation: ReadingReservation?,
    /**
     * G647: su primera lectura —la más antigua por `startedAt`— **si fue ella la que dejó el trozo leído**
     * (`finishedChunk`); null si no hay lecturas o si la primera no lo terminó. Su comprensión es la cifra de
     * la fila; sin comprensión, «sin medir». Una segunda lectura tras una primera abandonada ya lleva
     * ventaja, así que tampoco cuenta como primera.
     */
    val first: TextReading?,
)

/**
 * Los curados de la biblioteca para la pestaña «Corpus» (G647), por género (el orden del enum) y título
 * (sin tildes ni mayúsculas, como se busca).
 *
 * Recibe [entries], la biblioteca ya filtrada —la misma emisión que pinta «Libros»—, y no vuelve a
 * consultarla. Las lecturas solo se piden para los que se han empezado (`lastReadAt != null`): uno sin leer
 * no tiene ninguna. Quien lo llama lo vuelve a pedir solo cuando cambian los curados o su `lastReadAt`
 * (`distinctUntilChanged`), no con cada sesión guardada.
 */
class ObserveCorpus(private val readings: ObserveTextReadings) {
    operator fun invoke(entries: List<LibraryEntry>): Flow<List<CorpusEntry>> {
        val curated = entries.filter { it.text.isCurated }.sortedWith(CORPUS_ORDER)
        val started = curated.filter { it.lastReadAt != null }
        if (started.isEmpty()) return flowOf(curated.map { entryOf(it, first = null) })
        val firsts = started.map { entry -> readings(entry.text.id).map { entry.text.id to firstOf(it) } }
        return combine(firsts) { pairs ->
            val byText = pairs.toMap()
            curated.map { entryOf(it, byText[it.text.id]) }
        }
    }

    private fun entryOf(
        entry: LibraryEntry,
        first: TextReading?,
    ): CorpusEntry = CorpusEntry(
        text = entry.text,
        state = when {
            entry.finished -> CorpusState.READ
            entry.lastReadAt != null -> CorpusState.STARTED
            else -> CorpusState.UNREAD
        },
        reservation = entry.text.readingReservation,
        first = first,
    )

    /** La más antigua por su comienzo (y, dentro de una sesión, por su índice), si dejó el trozo leído. */
    private fun firstOf(readings: List<TextReading>): TextReading? =
        readings.minWithOrNull(compareBy<TextReading> { it.step.startedAt }.thenBy { it.step.stepIndex })
            ?.takeIf { it.step.finishedChunk }

    private companion object {
        val CORPUS_ORDER: Comparator<LibraryEntry> = compareBy<LibraryEntry> { it.text.genre.ordinal }
            .thenBy { SearchKey.of(it.text.title) }
            .thenBy { it.text.title }
            .thenBy { it.text.id }
    }
}
