package app.cleanguard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

object Notices {
    const val RUNNING = 1
    const val PROBLEM = 2

    fun running(c: Context): Notification = build(c, "running", R.string.note_running, R.string.note_running_text, NotificationManager.IMPORTANCE_LOW)

    fun problem(c: Context, text: Int) =
        manager(c).notify(PROBLEM, build(c, "problem", R.string.note_problem, text, NotificationManager.IMPORTANCE_HIGH))

    fun clearProblem(c: Context) = manager(c).cancel(PROBLEM)

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun build(c: Context, channel: String, title: Int, text: Int, importance: Int): Notification {
        manager(c).createNotificationChannel(NotificationChannel(channel, c.getString(title), importance))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(c.getString(title)).setContentText(c.getString(text))
            .setStyle(Notification.BigTextStyle().bigText(c.getString(text)))
            .setContentIntent(open).setOngoing(channel == "running").setOnlyAlertOnce(true).build()
    }
}
