package app.lectio.data.library

/**
 * El recorrido de la carpeta vigilada (G648), sin Android: `children` es la consulta al proveedor, y aquí solo
 * se decide **qué** se mira y en qué orden. No hay regla de formatos: qué es importable lo decide
 * `ImportDocument.canRead`, en `:domain`, y una segunda lista aquí anunciaría como nuevo lo que la importación
 * rechaza (G309).
 *
 * - **Por niveles**: primero todo lo que cuelga de la carpeta, después lo de sus subcarpetas, y así; y dentro de
 *   cada carpeta, por nombre. Con el tope, lo que se queda fuera es lo más hondo, no una rama entera al azar.
 * - **Hasta [MAX_DEPTH] niveles** 🟦: lo de la carpeta es el nivel 1. Con 3 cabe una biblioteca de Calibre
 *   (`Autor/Título/fichero`), que con uno solo no saldría nunca. Lo que haya más hondo no se mira.
 * - **Hasta [MAX_ENTRIES] entradas** 🟦, carpetas incluidas: el SAF no tiene consulta recursiva y cada carpeta
 *   es una consulta. Si queda algo sin mirar, [Walk.truncated] lo dice, para que el aviso lo diga también: un
 *   tope que corta en silencio escondería para siempre lo de detrás.
 * - **Sin ocultos**: lo que empieza por punto (`.algo`), fichero o carpeta, no se mira ni cuenta.
 */
internal object FolderWalk {
    /** Un hijo de una carpeta, tal como lo da el proveedor. */
    data class Child(
        val documentId: String,
        val name: String,
        val mimeType: String?,
        val isDirectory: Boolean,
    )

    /** Los ficheros mirados, en el orden del recorrido, y si quedó algo sin mirar por el tope de entradas. */
    data class Walk(
        val files: List<Child>,
        val truncated: Boolean,
    )

    /** 🟦 Niveles que se miran; lo de la carpeta elegida es el 1. */
    const val MAX_DEPTH = 3

    /** 🟦 Entradas que se miran, carpetas incluidas y ocultos fuera. */
    const val MAX_ENTRIES = 2_000

    /** Lo oculto, como `.nomedia` o `.thumbnails`: empieza por punto. */
    private const val HIDDEN_PREFIX = "."

    /** Por nombre sin distinguir mayúsculas; a igualdad, por nombre exacto y por id, para que el orden sea fijo. */
    private val byName: Comparator<Child> = compareBy(String.CASE_INSENSITIVE_ORDER, Child::name)
        .thenBy(Child::name)
        .thenBy(Child::documentId)

    /**
     * Recorre el árbol que empieza en [rootId]. [truncated][Walk.truncated] es true solo si de verdad quedaba una
     * entrada más: al llegar al tope se sigue mirando hasta encontrar la siguiente, sin guardarla.
     */
    fun walk(
        rootId: String,
        children: (parentId: String) -> List<Child>,
    ): Walk {
        val files = mutableListOf<Child>()
        // cada carpeta pendiente con el nivel de sus hijos: una cola, así que lo de arriba sale primero
        val pending = ArrayDeque<Pair<String, Int>>()
        pending.addLast(rootId to 1)
        var entries = 0
        var truncated = false
        while (pending.isNotEmpty() && !truncated) {
            val (parentId, depth) = pending.removeFirst()
            val visible = children(parentId).filterNot { it.name.startsWith(HIDDEN_PREFIX) }.sortedWith(byName)
            for (child in visible) {
                if (entries == MAX_ENTRIES) {
                    truncated = true
                    break
                }
                entries++
                when {
                    !child.isDirectory -> files += child
                    depth < MAX_DEPTH -> pending.addLast(child.documentId to depth + 1)
                }
            }
        }
        return Walk(files, truncated)
    }
}
