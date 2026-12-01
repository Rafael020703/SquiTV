package rsv.squitv.shared.catalog

import java.util.concurrent.TimeUnit

/** A short, bounded cache for successful detail responses within the same catalog account. */
class RecentContentDetails<T : Any>(private val capacity: Int) {
    private data class Entry<T>(val value: T, val fetchedAt: Long)
    private val entries = LinkedHashMap<Pair<String, Int>, Entry<T>>(capacity, 0.75f, true)

    @Synchronized
    fun get(account: String, id: Int): T? {
        val key = account to id
        val entry = entries[key] ?: return null
        if (System.nanoTime() - entry.fetchedAt < TimeUnit.MINUTES.toNanos(2)) return entry.value
        entries.remove(key)
        return null
    }

    @Synchronized
    fun put(account: String, id: Int, value: T) {
        entries[account to id] = Entry(value, System.nanoTime())
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun clear() = entries.clear()
}
