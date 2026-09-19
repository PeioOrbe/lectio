package app.lectio.feature.importer

/**
 * Las últimas [capacity] miniaturas pedidas (docs/05 §5, «rejilla perezosa»): en un libro de 400
 * páginas no caben todas en memoria, y las que se ven son siempre las últimas que se pidieron. Una
 * que se descarta y vuelve a verse se dibuja otra vez.
 */
internal class RecentCache<K, V>(private val capacity: Int) {
    init {
        require(capacity > 0) { "capacidad no positiva: $capacity" }
    }

    private val entries = object : LinkedHashMap<K, V>(capacity, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
    }

    /** Si está, y la cuenta como recién usada. */
    fun touch(key: K): Boolean = entries[key] != null

    fun put(
        key: K,
        value: V,
    ) {
        entries[key] = value
    }

    fun clear() = entries.clear()

    /** Una copia, para el estado de la pantalla. */
    fun snapshot(): Map<K, V> = LinkedHashMap(entries)

    private companion object {
        const val LOAD_FACTOR = 0.75f
    }
}
