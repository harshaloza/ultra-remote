package net.ultraremote.app.data

import android.content.Context
import net.ultraremote.app.domain.model.RecentConnection

/**
 * Minimal persistence for recent connections, backed by SharedPreferences.
 * No credentials are ever stored here (see PasswordVault) — only the Partner ID, its name, whether it is a
 * favourite, and the network address that wakes it.
 */
class RecentConnectionsStore(context: Context) {

    private val prefs = context.getSharedPreferences("recent_connections", Context.MODE_PRIVATE)

    fun load(): List<RecentConnection> {
        val raw = prefs.getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val parts = line.split("\u0001")
            if (parts.isEmpty() || parts[0].isBlank()) return@mapNotNull null
            RecentConnection(
                partnerId = parts[0],
                alias = parts.getOrElse(1) { "" },
                lastConnectedEpochMs = parts.getOrElse(2) { "0" }.toLongOrNull() ?: 0L,
                favourite = parts.getOrNull(3) == "1", // missing in lists saved by older versions
                wakeAddress = parts.getOrElse(4) { "" },
            )
        }.inOrder()
    }

    /** Marks the PC as used just now. It keeps the name it had, and [alias] is used only if it had none. */
    fun remember(partnerId: String, alias: String = "") {
        if (partnerId.isBlank()) return
        val (known, others) = load().partition { it.partnerId == partnerId }
        val before = known.firstOrNull() ?: RecentConnection(partnerId)
        val now = before.copy(alias = clean(before.alias.ifBlank { alias }), lastConnectedEpochMs = System.currentTimeMillis())
        save((listOf(now) + others).limited(MAX_ENTRIES))
    }

    fun rename(partnerId: String, alias: String) =
        save(load().map { if (it.partnerId == partnerId) it.copy(alias = clean(alias)) else it })

    fun setFavourite(partnerId: String, on: Boolean) =
        save(load().map { if (it.partnerId == partnerId) it.copy(favourite = on) else it })

    /** [address] is one that WakeAddress accepted, or blank to forget it. */
    fun setWakeAddress(partnerId: String, address: String) =
        save(load().map { if (it.partnerId == partnerId) it.copy(wakeAddress = address) else it })

    /** Names come from the user or the PC; these characters separate the stored fields. */
    private fun clean(name: String) = name.filterNot { it.isISOControl() }.take(60)

    fun remove(partnerId: String) = save(load().filterNot { it.partnerId == partnerId })

    /** Puts back a PC that was removed, with all that was known of it. */
    fun restore(pc: RecentConnection) = save((listOf(pc) + load().filterNot { it.partnerId == pc.partnerId }).limited(MAX_ENTRIES))

    private fun save(list: List<RecentConnection>) {
        val raw = list.joinToString("\n") {
            "${it.partnerId}\u0001${it.alias}\u0001${it.lastConnectedEpochMs}\u0001${if (it.favourite) 1 else 0}\u0001${it.wakeAddress}"
        }
        prefs.edit().putString(KEY, raw).apply()
    }

    private companion object {
        const val KEY = "entries_v1"
        const val MAX_ENTRIES = 20
    }
}

/** Favourites first, and the last used first among them and among the rest. */
fun List<RecentConnection>.inOrder(): List<RecentConnection> =
    sortedWith(compareByDescending<RecentConnection> { it.favourite }.thenByDescending { it.lastConnectedEpochMs })

/** Drops the PCs not used for the longest time, but never a favourite. */
fun List<RecentConnection>.limited(max: Int): List<RecentConnection> {
    val (favourites, rest) = inOrder().partition { it.favourite }
    return favourites + rest.take((max - favourites.size).coerceAtLeast(1))
}

/** Every word has to be in the name or the ID. The ID is found with and without its spaces. */
fun List<RecentConnection>.matching(query: String): List<RecentConnection> {
    val words = query.trim().split(Regex("\\s+"))
    val id = query.filterNot(Char::isWhitespace)
    return filter { pc ->
        pc.partnerId.contains(id, ignoreCase = true) ||
            words.all { pc.alias.contains(it, ignoreCase = true) || pc.partnerId.contains(it, ignoreCase = true) }
    }
}
