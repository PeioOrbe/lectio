package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionStepRecord
import java.time.Instant
import kotlinx.coroutines.flow.first

/*
 * La **sexta causa de exclusión** (fase 11, G676, decisión del usuario del 17-10-2026): una lectura **medida** —de
 * cualquier modo salvo el lector cómodo: libre, de un plan, la prueba de un nivel, la línea base, un experimento,
 * una transferencia— de un trozo del que **ya se habían leído palabras en páginas** antes de empezarla. Se guarda
 * como cualquier otra, pero queda fuera del análisis y del adaptativo, como las otras cinco
 * ([isExcludedFromAnalysis]): leída desde la palabra 0, su velocidad y su comprensión llevan dentro lo que ya se
 * leyó a gusto, y no son las de una primera lectura del trozo. «Seguir leyendo» y los pasos de una sesión con plan
 * eligen el siguiente trozo **sin terminar**, que puede estar empezado en páginas: G669 lo evita solo en «Medir», y
 * esto lo cierra para todas.
 *
 * **Qué cuenta como «leído antes»**: un fragmento del lector cómodo (`session_block` con `mode = COMFORT`) con al
 * menos una palabra (`wordsPresented > 0`), de un paso en páginas del **mismo trozo** —o del mismo texto, si la
 * lectura medida no tiene trozo, como las de la fase 1—, que **terminó** (`endedAt`) no más tarde de lo que
 * **empezó** la lectura medida (el `startedAt` de su paso; en una sesión de un texto, el de la sesión). De
 * cualquier sesión en páginas, cerrada o todavía abierta: lo que cuenta es que esas palabras se leyeron.
 *
 * **No se guarda nada nuevo** y no hay migración: el motivo es un hecho de los fragmentos que ya están en la base,
 * como las sondas releídas (G596, `rereadInPages`). Lo que sí se guarda es su consecuencia, `excludedFromAnalysis`,
 * y se guarda donde se guardan las otras cinco: **al cerrar la lectura** (`SessionLifecycle.finish`, `closedIn`).
 * Así cada puerta que ya lee esa columna —las consultas de SQL, el adaptativo (`isMeasuredIn`), el panel, la
 * tarjeta de retención, las estadísticas, el informe de un experimento y la exportación— la ve sin tocarla, y
 * ninguna puede quedarse sin ella. El motivo lo vuelve a deducir el paquete de investigación
 * (`read_in_pages_before`, con [readInPagesBeforeAmong]).
 *
 * **Lo que no cambia, igual que con las otras cinco**: la sesión sigue siendo entrenamiento (`isTraining`: cuenta
 * en el calendario de transferencia y contamina la línea base), el barrido del adaptativo la sigue recorriendo
 * (`closedWithoutOutcome`), donde entra sin observación y solo mueve la fatiga, la ficha la sigue listando con su
 * comprensión (`ObserveTextReadings`) y su trozo sigue contando como leído.
 */

/**
 * Si [reading] es una lectura medida de un trozo del que **ya se habían leído palabras en páginas** antes de
 * empezarla (la regla, arriba). Una lectura en páginas, sin texto o sin comienzo da false: la primera ya está fuera
 * por la quinta causa, y las otras dos no leyeron nada que se pudiera haber leído antes.
 *
 * [steps] tienen que traer los pasos del lector cómodo, abiertos o cerrados, y [blocks] sus fragmentos; los demás
 * no cuentan y pueden venir o no.
 */
fun readInPagesBefore(
    reading: SessionStepRecord,
    steps: List<SessionStepRecord>,
    blocks: List<BlockRecord>,
): Boolean = PagesRead.of(steps, blocks).before(reading)

/**
 * Los pasos de [steps] que cumplen [readInPagesBefore] con esos mismos [steps] y [blocks], por su sesión y su índice
 * (`sessionId` a `stepIndex`), de una sola pasada: es lo que usa el paquete de investigación, que tiene todos los
 * pasos y todos los fragmentos delante y marca cada fila de `steps.csv` y de `sessions.csv`.
 */
fun readInPagesBeforeAmong(
    steps: List<SessionStepRecord>,
    blocks: List<BlockRecord>,
): Set<Pair<String, Int>> {
    val pages = PagesRead.of(steps, blocks)
    return steps.filter { pages.before(it) }.mapTo(mutableSetOf()) { it.sessionId to it.stepIndex }
}

/**
 * [readInPagesBefore] de [reading] con lo que hay en la base. Solo pide lo que puede decidirlo: las lecturas del
 * texto de [reading] ([SessionRepository.observeReadingsOf]) y, si alguna es en páginas, de su trozo y empezó antes
 * que [reading], los fragmentos de sus sesiones. Una lectura sin texto, sin comienzo o en páginas no pide nada.
 *
 * Un paso en páginas que empezó **después** que [reading] no puede tener ningún fragmento que terminara antes: el
 * fragmento empieza, como pronto, cuando su sesión (`RecordComfortFragment`).
 */
internal suspend fun SessionRepository.wasReadInPagesBefore(reading: SessionStepRecord): Boolean {
    val start = reading.startedAt
    val text = reading.textId
    if (start == null || text == null || reading.mode == ReadingMode.COMFORT) return false
    val segment = reading.segmentId
    val inPages = observeReadingsOf(text).first().filter {
        it.mode == ReadingMode.COMFORT &&
            it.startedAt?.isAfter(start) == false &&
            (segment == null || it.segmentId == segment)
    }
    // sin lecturas en páginas que puedan contar, ningún fragmento que pedir
    val blocks = inPages.map { it.sessionId }.distinct().flatMap { blocksOf(it) }
    return readInPagesBefore(reading, inPages, blocks)
}

/**
 * Una lectura cerrada con su exclusión del análisis, **la sexta causa incluida**: [close] la da cerrada con la sexta
 * causa que se le pase. Primero sin ella, y **solo si con eso no queda ya fuera** ([excluded]) se deduce de la base
 * si alguna de [readings] se había leído antes en páginas ([wasReadInPagesBefore]) y se cierra otra vez con lo que
 * diga.
 *
 * La exclusión es una disyunción, así que no mirar la base cuando otra causa ya la aparta da lo mismo; y es lo que
 * deja sin consulta casi todos los cierres —una sesión a medias, una caducada a los 30 minutos (`closeExpired`), una
 * en páginas—. [readings] son las lecturas que la sesión o el paso miden: el espejo de una sesión de un texto, el
 * propio paso, o todos los pasos de una sesión con plan, que es como su fila suma la mala extracción de cualquiera.
 */
internal suspend fun <T> SessionRepository.closedWithPagesReadBefore(
    readings: List<SessionStepRecord>,
    excluded: (T) -> Boolean,
    close: (readInPagesBefore: Boolean) -> T,
): T {
    val withoutPages = close(false)
    return if (excluded(withoutPages) || readings.none { wasReadInPagesBefore(it) }) withoutPages else close(true)
}

/**
 * Cuándo terminó el **primer** fragmento en páginas con alguna palabra de cada trozo ([firstBySegment]) y de cada
 * texto ([firstByText]), sacado de los pasos `COMFORT` y sus fragmentos. Con eso, [before] es una búsqueda: si el
 * primero terminó no más tarde de lo que empezó la lectura, alguno lo hizo.
 */
private class PagesRead(
    private val firstBySegment: Map<String, Instant>,
    private val firstByText: Map<String, Instant>,
) {
    /** [readInPagesBefore] de [reading]: por su trozo, o por su texto si no tiene trozo. */
    fun before(reading: SessionStepRecord): Boolean {
        val start = reading.startedAt
        val segment = reading.segmentId
        val text = reading.textId
        val first = when {
            start == null || reading.mode == ReadingMode.COMFORT -> null
            segment != null -> firstBySegment[segment]
            text != null -> firstByText[text]
            else -> null
        }
        return start != null && first != null && !first.isAfter(start)
    }

    companion object {
        fun of(
            steps: List<SessionStepRecord>,
            blocks: List<BlockRecord>,
        ): PagesRead {
            val inPages = steps.filter { it.mode == ReadingMode.COMFORT }.associateBy { it.sessionId to it.stepIndex }
            val read = blocks
                .filter { it.mode == ReadingMode.COMFORT && it.wordsPresented > 0 }
                .mapNotNull { block -> inPages[block.sessionId to block.stepIndex]?.let { it to block.endedAt } }
            return PagesRead(
                firstBySegment = read.firstEndBy { it.segmentId },
                firstByText = read.firstEndBy { it.textId },
            )
        }

        private fun List<Pair<SessionStepRecord, Instant>>.firstEndBy(
            key: (SessionStepRecord) -> String?,
        ): Map<String, Instant> = mapNotNull { (step, end) -> key(step)?.let { it to end } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, ends) -> ends.min() }
    }
}
