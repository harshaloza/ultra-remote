package net.ultraremote.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import net.ultraremote.app.MainActivity
import net.ultraremote.app.R

/** Tells the user about a message from the PC while another app is in front. */
object ChatNotification {
    private const val CHANNEL = "chat"
    private const val ID = 2

    /** Android shows nothing when the user doesn't allow notifications. */
    fun show(context: Context, pc: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Messages from the PC", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val back = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_session)
                .setContentTitle("Message from ${pc.ifBlank { "the PC" }}")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(back)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)
}
