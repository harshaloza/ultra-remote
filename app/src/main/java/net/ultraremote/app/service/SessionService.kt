package net.ultraremote.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(intent?.getBooleanExtra(WAITING_FOR_CODE, false) == true), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        return START_NOT_STICKY // the session can't be brought back, so neither should this be
    }

    override fun onTaskRemoved(rootIntent: Intent?) = stopSelf()

    private fun notification(waitingForCode: Boolean): Notification {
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
            .setContentTitle(if (waitingForCode) "Your PC is waiting for the code" else "Connected to your PC")
            .setContentText(
                if (waitingForCode) "Tap to go back and enter it."
                else "Tap to go back. Ends after $AWAY_LIMIT_MINUTES minutes in another app, unless files are being copied."
            )
            .setContentIntent(back)
            .setOngoing(true)
            .build()
    }

    companion object {
        /** A forgotten session shouldn't stay open, or use data, for long. */
        const val AWAY_LIMIT_MINUTES = 10
        private const val CHANNEL = "session"
        private const val NOTIFICATION_ID = 1
        private const val WAITING_FOR_CODE = "waiting for code"

        /** Android refuses this when the app isn't in front; the session then simply ends sooner. */
        fun start(context: Context, waitingForCode: Boolean = false) {
            runCatching {
                context.startForegroundService(Intent(context, SessionService::class.java).putExtra(WAITING_FOR_CODE, waitingForCode))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SessionService::class.java))
        }
    }
}
