package app.vyta.ui.messages

import android.content.res.Resources
import app.vyta.R
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.UserMessage

/**
 * Russian text of an app-level message ("Обед записан · 486 ккал"). Takes [Resources] instead of being composable
 * so the snackbar effect can resolve it outside composition. Custom meal slots are not known here, so they get the
 * generic wording.
 */
fun UserMessage.toText(resources: Resources): String =
    when (this) {
        is UserMessage.EntryLogged -> {
            if (dayClosed) {
                resources.getString(R.string.message_entry_logged_closed_day)
            } else {
                val kcalText = resources.getString(R.string.message_kcal, NumberFormat.integer(kcal))
                val headline = slotKey.loggedHeadline(resources)
                resources.getString(R.string.message_entry_logged, headline, kcalText)
            }
        }

        is UserMessage.Copied -> {
            resources.getString(R.string.message_copied, copiedDateText(resources, date))
        }

        UserMessage.EntryDeleted -> {
            resources.getString(R.string.message_entry_deleted)
        }

        UserMessage.SyncRetried -> {
            resources.getString(R.string.message_sync_retried)
        }

        UserMessage.SendStarted -> {
            resources.getString(R.string.message_send_started)
        }

        UserMessage.UndoFailed -> {
            resources.getString(R.string.message_undo_failed)
        }

        UserMessage.PasswordChanged -> {
            resources.getString(R.string.message_password_changed)
        }

        UserMessage.ShareRequestSaved -> {
            resources.getString(R.string.message_share_request_saved)
        }
    }

/** The action label of a message, or null when it has none. */
fun UserMessage.actionLabel(resources: Resources): String? =
    when (this) {
        is UserMessage.EntryLogged -> resources.getString(R.string.action_undo)

        is UserMessage.Copied,
        UserMessage.EntryDeleted,
        UserMessage.SyncRetried,
        UserMessage.SendStarted,
        UserMessage.UndoFailed,
        UserMessage.PasswordChanged,
        UserMessage.ShareRequestSaved,
        -> null
    }

private fun String.loggedHeadline(resources: Resources): String =
    when (this) {
        MealSlotKeys.BREAKFAST -> resources.getString(R.string.message_logged_breakfast)
        MealSlotKeys.LUNCH -> resources.getString(R.string.message_logged_lunch)
        MealSlotKeys.DINNER -> resources.getString(R.string.message_logged_dinner)
        MealSlotKeys.SNACK -> resources.getString(R.string.message_logged_snack)
        else -> resources.getString(R.string.message_logged_generic)
    }

/** "30 ноября": the day a copy went to, with the year only when it is not the current one. */
private fun copiedDateText(resources: Resources, date: kotlinx.datetime.LocalDate): String {
    val month = resources.getStringArray(R.array.diary_months_genitive)[date.month.ordinal]
    return resources.getString(R.string.diary_date_day_month, date.day, month)
}
