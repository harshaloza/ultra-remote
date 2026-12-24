package net.ultraremote.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.ultraremote.app.data.SettingsStore
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

sealed interface UpdateState {
    data object Unknown : UpdateState
    data object Checking : UpdateState
    data object Newest : UpdateState
    /** @param problem why the last try didn't work. */
    data class Ready(val release: Release, val problem: String? = null) : UpdateState
    /** @param part from 0 to 1. */
    data class Loading(val release: Release, val part: Float) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class CheckFailed(val problem: String) : UpdateState
}

/**
 * Finds a newer version on our GitHub page and installs it when the user asks for that. Android itself
 * refuses a file that isn't this app, signed with the same key.
 */
object AppUpdater {
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private fun busy() = _state.value.let { it is UpdateState.Checking || it is UpdateState.Loading || it is UpdateState.Installing }

    /** When the app opens: quietly, not each time, and only if the user wants that. */
    fun checkNowAndThen(context: Context) {
        val store = SettingsStore(context)
        val since = System.currentTimeMillis() - store.updateCheckedAt
        if (store.lookForUpdates && (since !in 0..CHECK_EVERY_MS || _state.value is UpdateState.Unknown)) check(context, quiet = true)
    }

    fun check(context: Context, quiet: Boolean = false) {
        if (busy()) return
        val app = context.applicationContext
        val before = _state.value
        if (!quiet) _state.value = UpdateState.Checking
        scope.launch {
            val found = runCatching { Release.parse(ask(Release.LATEST)) }
            if (quiet && _state.value != before) return@launch // the user was faster
            found.onSuccess { release ->
                SettingsStore(app).updateCheckedAt = System.currentTimeMillis()
                val installed = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
                _state.value = if (release != null && Release.isNewer(release.version, installed)) UpdateState.Ready(release) else UpdateState.Newest
            }.onFailure {
                if (!quiet) _state.value = UpdateState.CheckFailed("Couldn't reach GitHub. Check the internet connection and try again.")
            }
        }
    }

    fun install(context: Context) {
        val release = (_state.value as? UpdateState.Ready)?.release ?: return
        val app = context.applicationContext
        _state.value = UpdateState.Loading(release, 0f)
        scope.launch {
            val file = File(app.cacheDir, "update.apk")
            try {
                download(release, file)
                _state.value = UpdateState.Installing(release)
                hand(app, file)
            } catch (e: ChecksumException) {
                _state.value = UpdateState.Ready(release, "The download was damaged. Try again.")
            } catch (e: IOException) {
                _state.value = UpdateState.Ready(release, "The download didn't finish. Try again.")
            } catch (e: Exception) {
                _state.value = UpdateState.Ready(release, "This phone couldn't start the update. Try again.")
            } finally {
                file.delete() // Android has its own copy by now
            }
        }
    }

    /** Android's answer about the install. A success isn't seen here: it ends the running app. */
    internal fun ended(problem: String?) {
        (_state.value as? UpdateState.Installing)?.let { _state.value = UpdateState.Ready(it.release, problem) }
    }

    private class ChecksumException : Exception()

    private fun open(url: String): HttpsURLConnection = (URL(url).openConnection() as HttpsURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "UltraRemote")
        if (responseCode != 200) throw IOException("Answer $responseCode").also { disconnect() }
    }

    private fun ask(url: String): String = open(url).run { try { inputStream.bufferedReader().use { it.readText() } } finally { disconnect() } }

    private fun download(release: Release, to: File) {
        val sum = MessageDigest.getInstance("SHA-256")
        val connection = open(release.url)
        try {
            connection.inputStream.use { from ->
                to.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > release.bytes) throw ChecksumException()
                        sum.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        _state.value = UpdateState.Loading(release, (done * 100 / release.bytes) / 100f)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (sum.digest().joinToString("") { "%02x".format(it) } != release.sha256) throw ChecksumException()
    }

    /** Gives the file to Android, which asks the user where it has to. */
    private fun hand(app: Context, file: File) {
        val installer = app.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } } // left from an earlier try
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            // An app may update itself without a further question, if Android agrees.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("app", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val answer = Intent(app, UpdateReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(app, 0, answer, flags).intentSender)
        }
    }
}

/** Hears from Android how the install goes. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val question = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                val asked = question != null && runCatching { context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                if (!asked) AppUpdater.ended("This phone couldn't ask about the update. Try again.")
            }
            PackageInstaller.STATUS_SUCCESS -> AppUpdater.ended(null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> AppUpdater.ended("The update was not installed.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> AppUpdater.ended("There isn't enough free space on this phone.")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                AppUpdater.ended("This version doesn't fit the installed app. Get it from our GitHub page.")
            else -> AppUpdater.ended("Android didn't install the update. Try again.")
        }
    }
}
