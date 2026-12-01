package app.vyta.reminders

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.vyta.MainActivity
import app.vyta.R
import app.vyta.shared.common.AppClock
import app.vyta.shared.reminders.DecideReminder
import app.vyta.shared.reminders.KeepRemindersInSync
import app.vyta.shared.reminders.ReminderDecision
import app.vyta.shared.reminders.ReminderId
import app.vyta.shared.reminders.ReminderScheduler
import app.vyta.shared.reminders.ScheduledReminder
import app.vyta.shared.settings.ReminderClock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

internal const val WORK_TAG = "vyta-reminder"
internal const val KEY_ID = "id"
internal const val KEY_MINUTE = "minute"
private const val CHANNEL_ID = "reminders"

/**
 * Daily local reminders without Google services: one chained one-time WorkManager job per reminder (unique by id).
 * WorkManager survives a reboot, so no boot receiver is needed; the job runs inexactly around the chosen minute,
 * which is right for a nudge. Every list change cancels all and enqueues the new set, so the jobs always equal
 * the settings.
 */
class WorkManagerReminderScheduler(
    private val context: Context,
    private val clock: AppClock,
) : ReminderScheduler {
    override fun reschedule(reminders: List<ScheduledReminder>) {
        val work = WorkManager.getInstance(context)
        work.cancelAllWorkByTag(WORK_TAG)
        reminders.forEach { enqueue(work, clock, it.id, it.minuteOfDay) }
    }
}

/** Unique work name of one fire time: a duplicate enqueue of the same fire is ignored, never replaces a running job. */
internal fun workName(id: ReminderId, fireAtMillis: Long) = "${id.key}@$fireAtMillis"

private fun enqueue(
    work: WorkManager,
    clock: AppClock,
    id: ReminderId,
    minuteOfDay: Int,
) {
    val now = clock.nowMillis()
    val fireAt = ReminderClock.nextFireMillis(now, minuteOfDay, clock.timeZone())
    val request =
        OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(fireAt - now, TimeUnit.MILLISECONDS)
            .setInputData(
                Data
                    .Builder()
                    .putString(KEY_ID, id.key)
                    .putInt(KEY_MINUTE, minuteOfDay)
                    .build(),
            ).addTag(WORK_TAG)
            .build()
    // KEEP, never REPLACE: the worker chains from inside its own run, and REPLACE would cancel the job that is
    // running (or a newer one that reschedule() just put in place). reschedule() cancels by tag first.
    work.enqueueUniqueWork(workName(id, fireAt), ExistingWorkPolicy.KEEP, request)
}

/**
 * Decides at fire time whether to nudge (nothing logged yet), posts the notification and chains tomorrow's job, but
 * only while the reminder is still switched on at this time: an off, hidden or moved reminder ends its chain here.
 */
class ReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params),
    KoinComponent {
    private val decide: DecideReminder by inject()
    private val keeper: KeepRemindersInSync by inject()
    private val clock: AppClock by inject()

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID)?.let(ReminderId::parse) ?: return Result.failure()
        val minute = inputData.getInt(KEY_MINUTE, -1).takeIf { it >= 0 } ?: return Result.failure()
        try {
            val decision = decide(id)
            if (decision is ReminderDecision.Remind) notify(applicationContext, decision)
        } finally {
            // Tomorrow's job is chained even when this one was skipped or failed: the reminder stays on until
            // switched off, and one bad day must not silence it for good.
            if (keeper.isStillScheduled(id, minute)) {
                enqueue(WorkManager.getInstance(applicationContext), clock, id, minute)
            }
        }
        return Result.success()
    }
}

/** Whether the system lets the app post notifications (always true before Android 13). */
fun canPostNotifications(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission") // checked by canPostNotifications just above
private fun notify(context: Context, decision: ReminderDecision.Remind) {
    if (!canPostNotifications(context)) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.reminders_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ),
    )
    val open =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    val title: String
    val text: String
    when (decision.id) {
        ReminderId.WeighIn -> {
            title = context.getString(R.string.reminder_weigh_title)
            text = context.getString(R.string.reminder_weigh_text)
        }

        is ReminderId.Meal -> {
            title =
                decision.mealName?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.reminder_meal_fallback_title)
            text = context.getString(R.string.reminder_meal_text)
        }
    }
    val notification =
        NotificationCompat
            .Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ph_fork_knife_fill)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            // Lock screen: a meal name is private; the public version says only that it is a reminder.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat
                    .Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_ph_fork_knife_fill)
                    .setContentTitle(context.getString(R.string.reminder_public_title))
                    .build(),
            ).build()
    // The reminder key is the notification tag: unique by construction, unlike a hash of it used as the id.
    NotificationManagerCompat.from(context).notify(decision.id.key, NOTIFICATION_ID, notification)
}

private const val NOTIFICATION_ID = 1
