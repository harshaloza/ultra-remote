package net.ultraremote.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import net.ultraremote.app.MainActivity
import net.ultraremote.app.R

/**
 * Shows that a session is running. Without it Android cuts the app's network a few seconds after the
 * user switches to another app, for example to paste text copied on the PC, or to look up the
 * two-factor code while signing in. It does no work itself.
 */
class SessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = this
        show(Doing.entries[intent?.getIntExtra(DOING, 0) ?: 0])
        return START_NOT_STICKY // the session can't be brought back, so neither should this be
    }

    override fun onDestroy() {
        running = null
    }

    private fun show(doing: Doing) {
        val plain = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        // Without saying so, Android silences the microphone once another app is in front.
        val speaking = if (doing == Doing.CALL && Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(doing), plain or speaking)
        } catch (e: RuntimeException) { // it may only say so while the app is in front
            if (speaking == 0) throw e
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(doing), plain)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) = stopSelf()

    private fun notification(doing: Doing): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Running session", NotificationManager.IMPORTANCE_LOW)
        )
        val back = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_session)
            .setContentTitle(
                when (doing) {
                    Doing.SESSION -> "Connected to your PC"
                    Doing.WAITING_FOR_CODE -> "Your PC is waiting for the code"
                    Doing.CALL -> "In a call with your PC"
                }
            )
            .setContentText(
                if (doing == Doing.WAITING_FOR_CODE) "Tap to go back and enter it."
                else if (doing == Doing.CALL) "Tap to go back or hang up."
                else "Tap to go back. Ends after $AWAY_LIMIT_MINUTES minutes in another app, unless files are being copied."
            )
            .setContentIntent(back)
            .setOngoing(true)
            .build()
    }

    enum class Doing { SESSION, WAITING_FOR_CODE, CALL }

    companion object {
        private var running: SessionService? = null

        /** A forgotten session shouldn't stay open, or use data, for long. */
        const val AWAY_LIMIT_MINUTES = 10
        private const val CHANNEL = "session"
        private const val NOTIFICATION_ID = 1
        private const val DOING = "doing"

        /** Android refuses this when the app isn't in front; the session then simply ends sooner. */
        fun start(context: Context, doing: Doing = Doing.SESSION) {
            // One that runs already can be changed from the background too.
            val now = running
            runCatching {
                if (now != null) now.show(doing)
                else context.startForegroundService(Intent(context, SessionService::class.java).putExtra(DOING, doing.ordinal))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SessionService::class.java))
        }
    }
}
