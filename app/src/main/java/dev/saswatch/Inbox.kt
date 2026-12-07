package dev.saswatch

import dev.saswatch.ble.Ancs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The last few iPhone notifications, for the Inbox screen. In memory only (like a
 * small recent-items cache): it empties if the app restarts, and the iPhone stays
 * the source of truth. Items vanish when the iPhone removes them.
 */
object Inbox {
    private const val MAX = 20

    data class Item(
        val n: Ancs.Notification,
        val style: Allowlist.Style,
        val canClear: Boolean,
        val at: Long = System.currentTimeMillis(),
    )

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    /** Newest first. */
    val items: StateFlow<List<Item>> = _items.asStateFlow()

    fun add(item: Item) = _items.update { list ->
        (listOf(item) + list.filter { it.n.uid != item.n.uid }).take(MAX)
    }

    fun remove(uid: Long) = _items.update { list -> list.filter { it.n.uid != uid } }
}
