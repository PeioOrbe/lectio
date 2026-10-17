package app.lectio.feature.bookreader.page

/**
 * Una caché de las [capacity] entradas usadas más recientemente: al pasar de ahí, se suelta la que lleva
 * más tiempo sin usarse. Sin cerrojo: la usa solo el hilo del paginador ([BookPaginator]).
 */
internal class Lru<K : Any, V : Any>(private val capacity: Int) {
    init {
        require(capacity > 0) { "una caché sin sitio no guarda nada: $capacity" }
    }

    private val entries = object : LinkedHashMap<K, V>(capacity, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
    }

    val size: Int get() = entries.size

    /** La entrada de [key], que pasa a ser la más reciente; null si no está. */
    operator fun get(key: K): V? = entries[key]

    /** Si [key] está, sin contarlo como uso. */
    operator fun contains(key: K): Boolean = entries.containsKey(key)

    /** La entrada de [key]; si no está, la que dé [make], que se guarda. */
    fun getOrPut(
        key: K,
        make: () -> V,
    ): V = entries[key] ?: make().also { entries[key] = it }

    fun clear() {
        entries.clear()
    }
}

private const val LOAD_FACTOR = 0.75f
