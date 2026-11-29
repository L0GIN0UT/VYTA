package app.vyta.ui.messages

import android.content.res.Resources
import app.vyta.R
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.UserMessage

/**
 * Russian text of an app-level message. Takes [Resources] instead of being composable so the snackbar effect can
 * resolve it outside composition. Custom meal slots are not known here, so they get the generic wording.
 */
fun UserMessage.toText(resources: Resources): String =
    when (this) {
        is UserMessage.EntryLogged -> {
            val kcalText = resources.getString(R.string.message_kcal, NumberFormat.integer(kcal))
            val slotName = slotKey.defaultSlotName(resources)
            if (slotName != null) {
                resources.getString(R.string.message_entry_logged_slot, slotName, kcalText)
            } else {
                resources.getString(R.string.message_entry_logged, kcalText)
            }
        }

        UserMessage.EntryDeleted -> {
            resources.getString(R.string.message_entry_deleted)
        }

        UserMessage.SyncRetried -> {
            resources.getString(R.string.message_sync_retried)
        }
    }

private fun String.defaultSlotName(resources: Resources): String? =
    when (this) {
        MealSlotKeys.BREAKFAST -> resources.getString(R.string.slot_breakfast)
        MealSlotKeys.LUNCH -> resources.getString(R.string.slot_lunch)
        MealSlotKeys.DINNER -> resources.getString(R.string.slot_dinner)
        MealSlotKeys.SNACK -> resources.getString(R.string.slot_snack)
        else -> null
    }
