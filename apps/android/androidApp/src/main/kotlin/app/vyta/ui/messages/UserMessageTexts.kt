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
        is UserMessage.EntryLogged -> if (dayClosed) {
            resources.getString(R.string.message_entry_logged_closed_day)
        } else {
            val kcalText = resources.getString(R.string.message_kcal, NumberFormat.integer(kcal))
            val headline = slotKey.loggedHeadline(resources)
            resources.getString(R.string.message_entry_logged, headline, kcalText)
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
