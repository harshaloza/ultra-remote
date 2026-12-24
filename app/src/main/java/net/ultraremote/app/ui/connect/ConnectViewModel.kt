package net.ultraremote.app.ui.connect

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ultraremote.app.data.RecentConnectionsStore
import net.ultraremote.app.domain.model.RecentConnection
import net.ultraremote.app.wake.WakeOnLan

class ConnectViewModel(app: Application) : AndroidViewModel(app) {

    private val store = RecentConnectionsStore(app)
    private val lan = WakeOnLan(app)

    private val _notices = Channel<String>(Channel.CONFLATED)
    val notices: Flow<String> = _notices.receiveAsFlow()

    private val _recent = MutableStateFlow(store.load())
    val recent: StateFlow<List<RecentConnection>> = _recent.asStateFlow()

    private val _partnerId = MutableStateFlow("")
    val partnerId: StateFlow<String> = _partnerId.asStateFlow()

    private val _password = MutableStateFlow("")
    val password: StateFlow<String> = _password.asStateFlow()

    fun onPartnerIdChange(value: String) { _partnerId.value = value.filter { !it.isWhitespace() } }
    fun onPasswordChange(value: String) { _password.value = value }

    fun pick(connection: RecentConnection) { _partnerId.value = connection.partnerId }

    fun remember(partnerId: String) {
        store.remember(partnerId)
        _recent.value = store.load()
    }

    fun reload() { _recent.value = store.load() }

    fun setFavourite(partnerId: String, on: Boolean) {
        store.setFavourite(partnerId, on)
        reload()
    }

    fun wake(pc: RecentConnection) {
        viewModelScope.launch {
            val sent = withContext(Dispatchers.IO) { lan.wake(pc.wakeAddress) }
            _notices.trySend(
                if (sent) "Wake signal sent. Give the PC about a minute, then connect."
                else "Not sent. Join the same Wi-Fi as the PC first."
            )
        }
    }

    /** Null if the PC doesn't tell. */
    suspend fun findWakeAddress(partnerId: String): String? = withContext(Dispatchers.IO) { lan.find(partnerId) }

    fun setWakeAddress(partnerId: String, address: String) {
        store.setWakeAddress(partnerId, address)
        reload()
    }

    fun rename(partnerId: String, name: String) {
        store.rename(partnerId, name)
        reload()
    }

    fun forget(partnerId: String) {
        store.remove(partnerId)
        _recent.value = store.load()
    }

    val canConnect: Boolean get() = _partnerId.value.isNotBlank()
}
