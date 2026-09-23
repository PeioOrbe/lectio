package app.lectio.domain

import app.lectio.core.model.TextRecord

/**
 * Un texto candidato para los pasos de lectura que no son del nivel, con sus trozos sin leer
 * **seguidos** desde el que propone «Seguir leyendo» ([TextOverview.unreadRun]).
 */
internal class ChunkRun(
    val text: TextRecord,
    val overview: TextOverview,
    val chunks: List<ChunkEntry>,
) {
    /** El trozo [entry] de este texto, como lo lee un paso. */
    fun planned(entry: ChunkEntry): PlannedText = PlannedText(
        text = text,
        segment = entry.segment,
        chunkPosition = if (overview.chunkCount > 1) {
            ChunkPosition(entry.position, overview.chunkCount, entry.segment.label)
        } else {
            null
        },
    )
}

/**
 * Qué trozos leen los pasos de lectura que no son del nivel (docs/fase-6-diseno.md §3.1), a partir de
 * las rachas de los textos candidatos **en su orden de preferencia**: los propios antes que los del
 * corpus, y entre ellos el de «Seguir leyendo» primero. Funciones puras: quien las llama trae las rachas.
 *
 * **La completa** lee cuatro, en el orden de sus pasos: el 1 (fijaciones), el par (3 y 5) y el 7
 * (grupos). El par son dos trozos seguidos del mismo texto —la «dificultad equiparada» de docs/07 §7.1
 * sale así por construcción—, y dentro de un texto los trozos se leen siempre en su orden. La regla, en
 * dos intentos:
 * 1. El paso 1 lee el primer trozo disponible —el de «Seguir leyendo»—; el par, los dos primeros del
 *    primer texto al que le queden dos seguidos; el paso 7, el siguiente de ese texto o, si no le queda,
 *    el primer disponible. Con un texto largo, los cuatro son seguidos del mismo texto.
 * 2. Si así no hay par —al texto de «Seguir leyendo» le quedaban justo dos, y el paso 1 se llevó uno—,
 *    el par va primero con los dos, y los pasos 1 y 7 leen de los otros textos.
 *
 * **La corta** con el paso de fijaciones lee uno: el primero disponible.
 */
internal object PlanChunks {
    /** Un trozo elegido, con su texto. */
    class Picked(
        val run: ChunkRun,
        val entry: ChunkEntry,
    ) {
        val planned: PlannedText get() = run.planned(entry)
    }

    /** Lo que pide la completa: cuatro trozos, dos de ellos seguidos del mismo texto. */
    val FULL_REQUIREMENT = ReadingRequirement(chunks = 4, consecutive = 2)

    /** Lo que pide la corta con el paso de fijaciones: un trozo. */
    val SINGLE_REQUIREMENT = ReadingRequirement(chunks = 1, consecutive = 1)

    /** Los trozos de los pasos 1, 3, 5 y 7 de la completa, en ese orden; null si no alcanzan. */
    fun full(runs: List<ChunkRun>): List<Picked>? = singleFirst(runs) ?: pairFirst(runs)

    /** El trozo del paso de fijaciones de la corta; null si no hay ninguno. */
    fun single(runs: List<ChunkRun>): List<Picked>? = Queues(runs).takeFirst()?.let { listOf(it) }

    private fun singleFirst(runs: List<ChunkRun>): List<Picked>? {
        val queues = Queues(runs)
        val first = queues.takeFirst()
        val pairRun = queues.firstWithAtLeast(2)
        if (first == null || pairRun == null) return null
        val pair = listOf(queues.take(pairRun), queues.take(pairRun))
        return (queues.takeFrom(pairRun) ?: queues.takeFirst())?.let { last -> listOf(first) + pair + last }
    }

    private fun pairFirst(runs: List<ChunkRun>): List<Picked>? {
        val queues = Queues(runs)
        val pairRun = queues.firstWithAtLeast(2) ?: return null
        val pair = listOf(queues.take(pairRun), queues.take(pairRun))
        // el paso 1 va antes que el par: de otro texto, o leería un trozo de este antes que los del par
        val first = queues.takeFirst(except = pairRun)
        val last = first?.let { queues.takeFrom(pairRun) ?: queues.takeFirst() }
        return if (first != null && last != null) listOf(first) + pair + last else null
    }

    /** Lo que queda de cada racha mientras se reparte, por el índice de su texto en el orden de preferencia. */
    private class Queues(private val runs: List<ChunkRun>) {
        private val left = runs.map { ArrayDeque(it.chunks) }

        fun firstWithAtLeast(n: Int): Int? = left.indexOfFirst { it.size >= n }.takeIf { it >= 0 }

        fun take(run: Int): Picked = Picked(runs[run], left[run].removeFirst())

        fun takeFrom(run: Int): Picked? = left[run].firstOrNull()?.let { take(run) }

        fun takeFirst(except: Int? = null): Picked? =
            left.indices.firstOrNull { it != except && left[it].isNotEmpty() }?.let { take(it) }
    }
}
