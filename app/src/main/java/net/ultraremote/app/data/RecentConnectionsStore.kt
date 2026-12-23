package net.ultraremote.app.data

import android.content.Context
import net.ultraremote.app.domain.model.RecentConnection

/**
 * Minimal persistence for recent connections, backed by SharedPreferences.
 * No credentials are ever stored here — only the Partner ID and an optional alias.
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
            )
        }.sortedByDescending { it.lastConnectedEpochMs }
    }

    /** Puts the PC first in the list. It keeps the name it had, and [alias] is used only if it had none. */
    fun remember(partnerId: String, alias: String = "") {
        if (partnerId.isBlank()) return
        val name = load().firstOrNull { it.partnerId == partnerId }?.alias.orEmpty().ifBlank { alias }
        val existing = load().filterNot { it.partnerId == partnerId }
        val updated = (listOf(
            RecentConnection(partnerId, clean(name), System.currentTimeMillis())
        ) + existing).take(MAX_ENTRIES)
        save(updated)
    }

    fun rename(partnerId: String, alias: String) =
        save(load().map { if (it.partnerId == partnerId) it.copy(alias = clean(alias)) else it })

    /** Names come from the user or the PC; these characters separate the stored fields. */
    private fun clean(name: String) = name.filterNot { it.isISOControl() }.take(60)

    fun remove(partnerId: String) = save(load().filterNot { it.partnerId == partnerId })

    private fun save(list: List<RecentConnection>) {
        val raw = list.joinToString("\n") {
            "${it.partnerId}\u0001${it.alias}\u0001${it.lastConnectedEpochMs}"
        }
        prefs.edit().putString(KEY, raw).apply()
    }

    private companion object {
        const val KEY = "entries_v1"
        const val MAX_ENTRIES = 20
    }
}
