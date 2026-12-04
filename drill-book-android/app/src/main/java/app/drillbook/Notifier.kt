package app.drillbook

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.drillbook.core.CoachNote
import app.drillbook.core.FeedbackRequest
import app.drillbook.ui.Focus
import app.drillbook.ui.Tab

/**
 * Notifications that open the exact place they talk about: a watch workout opens its feedback
 * card on Today, a plan update opens that review on Coach. Shown only while the app is in the background.
 */
object Notifier {
    private const val FEEDBACK = "workout-feedback"
    private const val COACH = "coach-updates"
    const val EXTRA_LINK = "drillbook.link"
    private const val COACH_ID = 7001

    fun askForFeedback(context: Context, request: FeedbackRequest) {
        if (!allowed(context)) return
        channel(context, FEEDBACK, "Workout feedback", "Asks how a workout went so your coach can adjust the plan")
        val n = NotificationCompat.Builder(context, FEEDBACK)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("How did it go?")
            .setContentText("${request.title}. Tell your coach in a few words, or by voice.")
            .setContentIntent(open(context, request.sessionId.hashCode(), Focus.link(Tab.Today, Focus.feedback(request.sessionId))))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(request.sessionId.hashCode(), n) }
    }

    fun planUpdated(context: Context, note: CoachNote) {
        if (!allowed(context)) return
        channel(context, COACH, "Coach updates", "When your coach changes the plan")
        val text = note.changes.firstOrNull() ?: note.motivation
        val n = NotificationCompat.Builder(context, COACH)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle(if (note.changes.isEmpty()) "Your coach reviewed your training" else "Your coach updated the plan")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(note.changes.joinToString("\n").ifBlank { note.motivation }))
            .setContentIntent(open(context, COACH_ID, Focus.link(Tab.Coach, Focus.review(note.at))))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(COACH_ID, n) }
    }

    fun cancel(context: Context, sessionId: String) {
        NotificationManagerCompat.from(context).cancel(sessionId.hashCode())
    }

    private fun open(context: Context, code: Int, link: String) = PendingIntent.getActivity(
        context, code,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_LINK, link),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channel(context: Context, id: String, name: String, desc: String) {
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply { description = desc }
            )
        }
    }
}
