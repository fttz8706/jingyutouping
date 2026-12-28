// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.photo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

data class Slide(
    val jpeg: ByteArray? = null,
    val photoId: Long = 0,
    val rotation: Int = 0,
    val index: Int = 0,
    val count: Int = 0,
    val pending: List<Long> = emptyList(),
    val auto: Boolean = false,
    val seconds: Int = 5,
    val shuffled: Boolean = false,
    val loop: Boolean = true,
    val usedBytes: Int = 0,
    val maxBytes: Int,
    val generation: Long = 0,
    val revision: Long = 0,
    val schedule: Long = 0
)

/** The TV owns both the photos and their playback order. No copy of the JPEG for rotation. */
class PhotoAlbum(private val maxBytes: Int, private val random: Random = Random.Default) {
    private class Photo(val id: Long, val bytes: ByteArray, var rotation: Int = 0)
    private val order = mutableListOf<Photo>()
    private var nextId = 1L
    private val inbox = linkedMapOf<Long, ByteArray>()
    private val state = MutableStateFlow(Slide(maxBytes = maxBytes))
    val slide = state.asStateFlow()

    enum class Upload { ADDED, FULL, STALE }

    @Synchronized
    fun submit(bytes: ByteArray, generation: Long): Upload {
        val old = state.value
        if (old.generation != generation) return Upload.STALE
        if (inbox.size >= 8 || !fits(old, bytes)) return Upload.FULL
        inbox[nextId++] = bytes
        publishInbox(old, old.usedBytes + bytes.size)
        return Upload.ADDED
    }

    @Synchronized fun preview(id: Long): ByteArray? = inbox[id]

    @Synchronized
    fun review(id: Long, accept: Boolean): Boolean {
        val bytes = inbox.remove(id) ?: return false
        val old = state.value
        if (accept) insert(bytes, old.copy(pending = inbox.keys.toList()), old.usedBytes)
        else publishInbox(old, old.usedBytes - bytes.size)
        return true
    }

    @Synchronized
    fun discardInbox() {
        if (inbox.isEmpty()) return
        val old = state.value
        val freed = inbox.values.sumOf { it.size }
        inbox.clear()
        publishInbox(old, old.usedBytes - freed)
    }

    private fun publishInbox(old: Slide, bytes: Int) {
        state.value = old.copy(usedBytes = bytes, revision = old.revision + 1, pending = inbox.keys.toList())
    }

    private fun fits(old: Slide, bytes: ByteArray) =
        order.size + inbox.size < LIMIT && bytes.size <= maxBytes - old.usedBytes

    @Synchronized
    fun append(bytes: ByteArray, generation: Long): Upload {
        val old = state.value
        if (generation != old.generation) return Upload.STALE
        if (!fits(old, bytes)) return Upload.FULL
        insert(bytes, old, old.usedBytes + bytes.size)
        return Upload.ADDED
    }

    private fun insert(bytes: ByteArray, old: Slide, usedBytes: Int) {
        val photo = Photo(nextId++, bytes)
        // During shuffle, insert into the unplayed part only.
        val at = if (old.shuffled) random.nextInt(old.index + 1, order.size + 1) else order.size
        order.add(at, photo)
        publish(old.copy(usedBytes = usedBytes, revision = old.revision + 1), restart = false)
    }

    private fun publish(next: Slide, restart: Boolean = true) {
        val photo = order[next.index]
        state.value = next.copy(jpeg = photo.bytes, photoId = photo.id, rotation = photo.rotation,
            count = order.size, auto = next.auto && order.size > 1,
            schedule = if (restart) next.schedule + 1 else next.schedule)
    }

    private fun clear(old: Slide) {
        order.clear()
        inbox.clear()
        state.value = Slide(maxBytes = maxBytes, generation = old.generation + 1,
            revision = old.revision + 1, schedule = old.schedule + 1)
    }

    /** Refuse a timer belonging to a different photo, interval or playback session. */
    @Synchronized
    fun tick(schedule: Long) {
        val old = state.value
        if (!old.auto || old.schedule != schedule) return
        val next = (old.index + 1) % order.size
        if (next == 0 && old.shuffled) shuffleRound(old.photoId)
        publish(old.copy(index = next, auto = old.loop || next != order.lastIndex))
    }

    private fun shuffleRound(lastId: Long) {
        order.shuffle(random)
        if (order.first().id == lastId) order.add(order.removeAt(0))
    }

    /** The caller can bind a pending confirmation to a specific image or collection. */
    @Synchronized
    @JvmOverloads
    fun change(action: String, photoId: Long? = null, revision: Long? = null): Boolean {
        val old = state.value
        if (photoId != null && photoId != old.photoId || revision != null && revision != old.revision) return false
        if (action == "clear") {
            clear(old)
            return true
        }
        if (order.isEmpty()) return false
        val current = order[old.index]
        when (action) {
            "prev" -> publish(old.copy(index = (old.index + order.lastIndex) % order.size, auto = false))
            "next" -> publish(old.copy(index = (old.index + 1) % order.size, auto = false))
            "play", "pause", "toggle" -> {
                val play = action == "play" || action == "toggle" && !old.auto
                if (play && order.size == 1) return false
                val restart = play && !old.loop && old.index == order.lastIndex
                if (restart && old.shuffled) shuffleRound(old.photoId)
                publish(old.copy(index = if (restart) 0 else old.index, auto = play))
            }
            "interval3", "interval5", "interval10" -> publish(old.copy(seconds = action.drop(8).toInt()))
            "random", "ordered" -> {
                val shuffle = action == "random"
                if (shuffle == old.shuffled) return true
                if (shuffle) {
                    order.removeAt(old.index)
                    order.shuffle(random)
                    order.add(0, current)
                } else order.sortBy { it.id }
                val index = order.indexOf(current)
                publish(old.copy(shuffled = shuffle, index = index,
                    auto = old.auto && (old.loop || index != order.lastIndex)))
            }
            "loop", "once" -> publish(old.copy(loop = action == "loop",
                auto = old.auto && (action == "loop" || old.index != order.lastIndex)))
            "rotate" -> {
                current.rotation = (current.rotation + 90) % 360
                publish(old.copy(auto = false))
            }
            "remove" -> {
                order.removeAt(old.index)
                if (order.isEmpty()) clear(old)
                else publish(old.copy(index = minOf(old.index, order.lastIndex), auto = false,
                    usedBytes = old.usedBytes - current.bytes.size, revision = old.revision + 1))
            }
            else -> return false
        }
        return true
    }

    companion object { const val LIMIT = 40 }
}
