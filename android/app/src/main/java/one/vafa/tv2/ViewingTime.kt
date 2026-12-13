package one.vafa.tv2

// One session spans buffering and pauses, but only actively playing intervals count.
class ViewingTime(private val credit: (String, Long) -> Unit) {
    private var channel: String? = null
    private var started: Long? = null
    private var accumulated = 0L
    private var credited = 0L

    fun update(id: String?, playing: Boolean, now: Long) {
        started?.let { accumulated += (now - it).coerceAtLeast(0) }
        if (accumulated >= 15_000 && accumulated > credited) {
            channel?.let { credit(it, accumulated - credited) }
            credited = accumulated
        }
        if (id != channel) {
            channel = id
            accumulated = 0
            credited = 0
        }
        started = if (id != null && playing) now else null
    }
}

fun Section.rankedByViewingTime(times: Map<String, Long>): Section {
    if (key == "Recent" || times.isEmpty()) return this
    // Stable sort preserves the catalog's order for ties and unseen channels.
    return copy(rows = rows.sortedByDescending { times[it.id] ?: 0L })
}
