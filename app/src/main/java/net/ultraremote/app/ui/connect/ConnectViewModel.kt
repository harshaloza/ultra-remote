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
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.connection.SetupCode
import net.ultraremote.app.data.SettingsStore
import net.ultraremote.app.data.RecentConnectionsStore
import net.ultraremote.app.domain.model.RecentConnection
import net.ultraremote.app.lock.PasswordVault
import net.ultraremote.app.shortcut.PcShortcuts
import net.ultraremote.app.wake.WakeOnLan

class ConnectViewModel(app: Application) : AndroidViewModel(app) {

    private val store = RecentConnectionsStore(app)
    private val lan = WakeOnLan(app)
    val vault = PasswordVault(app)
    private val shortcuts = PcShortcuts(app)
    val canAddToHome: Boolean = shortcuts.supported

    /** The PCs whose password is saved, and whether the phone's fingerprint can be used now. */
    private val _locked = MutableStateFlow(vault.ids())
    val locked: StateFlow<Set<String>> = _locked.asStateFlow()
    private val _canLock = MutableStateFlow(vault.usable)
    val canLock: StateFlow<Boolean> = _canLock.asStateFlow()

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
        reload()
    }

    fun reload() {
        val pcs = store.load()
        _recent.value = pcs
        vault.forgetAllBut(pcs.map { it.partnerId }.toSet())
        _locked.value = vault.ids()
        _canLock.value = vault.usable
        shortcuts.update(pcs)
    }

    fun addToHome(pc: RecentConnection) {
        if (!shortcuts.add(pc)) tell("Your home screen didn't accept the shortcut.")
    }

    fun tell(notice: String) { _notices.trySend(notice) }

    /** Hands the password to the session about to open. @param toSave its locked form, kept only if the PC accepts it. */
    fun offer(partnerId: String, password: String, toSave: String? = null, wasSaved: Boolean = false, scanned: Boolean = false) {
        ConnectionManager.offerPassword(password) { right ->
            if (right && toSave != null) {
                vault.put(partnerId, toSave)
                tell("Password saved. Next time, tap the PC and use your fingerprint.")
            } else if (!right && wasSaved) {
                vault.forget(partnerId)
                tell("The PC didn't accept the saved password, so it was removed. Type the new one.")
            } else if (!right && scanned) {
                tell("That code was used already, or it is older than two minutes. Show a new one on the PC and scan it.")
            } else if (!right && toSave != null) {
                tell("The password was wrong, so it was not saved.")
            }
            _locked.value = vault.ids()
        }
    }

    /** Whether the code would move this phone away from the server it uses now. */
    fun needsQuestion(code: SetupCode): Boolean =
        ConnectionManager.serverSet && (ConnectionManager.rendezvousHost != code.host || ConnectionManager.serverKey != code.key)

    fun useServer(code: SetupCode) {
        ConnectionManager.rendezvousHost = code.host
        ConnectionManager.serverKey = code.key
        ConnectionManager.web = code.web
        SettingsStore(getApplication()).run {
            serverHost = code.host
            serverKey = code.key
            web = code.web
        }
    }

    fun forgetPassword(partnerId: String) {
        vault.forget(partnerId)
        reload()
    }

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

    /** Removes the PC and its saved password at once. The result puts both back; the password stays locked all the time. */
    fun forget(pc: RecentConnection): () -> Unit {
        val sealed = vault.sealed(pc.partnerId)
        store.remove(pc.partnerId)
        reload()
        return {
            store.restore(pc)
            if (sealed != null) vault.put(pc.partnerId, sealed)
            reload()
        }
    }

    val canConnect: Boolean get() = _partnerId.value.isNotBlank()
}
