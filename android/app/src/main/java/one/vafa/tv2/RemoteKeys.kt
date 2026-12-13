package one.vafa.tv2

/** Consume only the rest of the gesture that opened the controls. */
class RemoteKeys {
    private val pending = mutableMapOf<Pair<Int, Int>, Long>()

    fun consumePress(device: Int, key: Int, downTime: Long) {
        pending[device to key] = downTime
    }

    fun isContinuation(device: Int, key: Int, downTime: Long, released: Boolean, repeats: Int): Boolean {
        val token = device to key
        val previous = pending[token] ?: return false
        if (released || repeats == 0 || previous != downTime) pending.remove(token)
        return previous == downTime && (released || repeats > 0)
    }

    fun clear() = pending.clear()
}
