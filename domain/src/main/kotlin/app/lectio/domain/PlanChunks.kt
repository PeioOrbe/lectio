package app.lectio.domain

import app.lectio.core.model.TextRecord

/**
 * Un texto candidato para los pasos de lectura que no son del nivel, con sus trozos sin leer en el orden
 * en que se leerían, desde el que propone «Seguir leyendo» ([TextOverview.unreadQueue]). Dos seguidos en
 * la lista no tienen por qué serlo en el texto: entre ellos puede haber uno ya leído.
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
 * Qué trozos leen los pasos de lectura que no son del nivel (docs/07 §7.1), a partir de
 * los trozos sin leer de los textos candidatos **en su orden de preferencia**: los propios antes que los
 * del corpus, y entre ellos el de «Seguir leyendo» primero. Funciones puras: quien las llama trae los
 * textos con sus trozos ([ChunkRun]).
 *
 * **La completa** lee cuatro, en el orden de sus pasos: el 1 (fijaciones), el par (3 y 5) y el 7
 * (grupos). El par son dos trozos seguidos del mismo texto —la «dificultad equiparada» de docs/07 §7.1
 * sale así por construcción—: los dos siguientes que le quedan a un texto, si son seguidos de verdad
 * (sin uno leído entre ellos). Dentro de un texto los trozos se leen siempre en su orden, y un texto se
 * agota antes de pasar al siguiente. La regla, en dos intentos:
 * 1. El paso 1 lee el primer trozo disponible —el de «Seguir leyendo»—; el par, los dos siguientes del
 *    primer texto al que le queden dos seguidos; el paso 7, el siguiente de ese texto o, si no le queda,
 *    el primer disponible. Con un texto largo, los cuatro son del mismo texto.
 * 2. Si así no hay par —al texto de «Seguir leyendo» le quedaban justo dos, el paso 1 se llevó uno y
 *    ningún otro texto tiene dos seguidos—, el par va primero con esos dos, y los pasos 1 y 7 leen de
 *    los otros textos.
 *
 * **Con el corpus primero** (`UserPreferences.trainingCorpusFirst`, G934) el paso 7 no sigue en el texto del
 * par: lee el primero disponible, como el paso 1, que en ese orden es otro texto del corpus. Los textos del
 * corpus son de un trozo y no dan par, así que el par sigue en un texto propio; sin esto, el paso 7 leería
 * también de él y solo el paso 1 sería del corpus.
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

    /**
     * Los trozos de los pasos 1, 3, 5 y 7 de la completa, en ese orden; null si no alcanzan. Con
     * [lastFromPairText] a false, el paso 7 lee el primero disponible y no el siguiente del par (G934).
     */
    fun full(
        runs: List<ChunkRun>,
        lastFromPairText: Boolean = true,
    ): List<Picked>? = singleFirst(runs, lastFromPairText) ?: pairFirst(runs, lastFromPairText)

    /** El trozo del paso de fijaciones de la corta; null si no hay ninguno. */
    fun single(runs: List<ChunkRun>): List<Picked>? = Queues(runs).takeFirst()?.let { listOf(it) }

    private fun singleFirst(
        runs: List<ChunkRun>,
        lastFromPairText: Boolean,
    ): List<Picked>? {
        val queues = Queues(runs)
        val first = queues.takeFirst()
        val pairRun = queues.firstWithPair()
        if (first == null || pairRun == null) return null
        val pair = listOf(queues.take(pairRun), queues.take(pairRun))
        return queues.takeLast(pairRun, lastFromPairText)?.let { last -> listOf(first) + pair + last }
    }

    private fun pairFirst(
        runs: List<ChunkRun>,
        lastFromPairText: Boolean,
    ): List<Picked>? {
        val queues = Queues(runs)
        val pairRun = queues.firstWithPair() ?: return null
        val pair = listOf(queues.take(pairRun), queues.take(pairRun))
        // el paso 1 va antes que el par: de otro texto, o leería un trozo de este antes que los del par
        val first = queues.takeFirst(except = pairRun)
        val last = first?.let { queues.takeLast(pairRun, lastFromPairText) }
        return if (first != null && last != null) listOf(first) + pair + last else null
    }

    /** Lo que le queda a cada texto mientras se reparte, por su índice en el orden de preferencia. */
    private class Queues(private val runs: List<ChunkRun>) {
        private val left = runs.map { ArrayDeque(it.chunks) }

        /** El primer texto cuyos dos trozos siguientes son seguidos en el texto: el que da el par. */
        fun firstWithPair(): Int? = left.indexOfFirst { it.startsWithPair() }.takeIf { it >= 0 }

        private fun ArrayDeque<ChunkEntry>.startsWithPair(): Boolean =
            size >= 2 && this[1].position == this[0].position + 1

        fun take(run: Int): Picked = Picked(runs[run], left[run].removeFirst())

        fun takeFrom(run: Int): Picked? = left[run].firstOrNull()?.let { take(run) }

        /** El del paso 7: el siguiente del texto del par si [fromPairText] y le queda, o el primero disponible. */
        fun takeLast(
            pairRun: Int,
            fromPairText: Boolean,
        ): Picked? = (if (fromPairText) takeFrom(pairRun) else null) ?: takeFirst()

        fun takeFirst(except: Int? = null): Picked? =
            left.indices.firstOrNull { it != except && left[it].isNotEmpty() }?.let { take(it) }
    }
}
