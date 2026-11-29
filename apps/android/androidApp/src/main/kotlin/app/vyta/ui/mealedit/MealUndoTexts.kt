package app.vyta.ui.mealedit

import android.content.res.Resources
import app.vyta.R
import app.vyta.shared.presentation.diary.MealUndo
import app.vyta.ui.diary.SnackSpec
import app.vyta.ui.diary.dateText
import java.util.Locale

private val Russian: Locale = Locale.forLanguageTag("ru")

/**
 * Snackbar for a finished editor action with its "Отменить". Used by the editor and, when the editor was closed
 * before the snackbar ran out, by the diary that inherits it.
 */
internal fun MealUndo.toSnack(resources: Resources, onUndo: () -> Unit): SnackSpec {
    val undoLabel = resources.getString(R.string.action_undo)
    return when (this) {
        is MealUndo.Deleted -> {
            val name = this.name ?: resources.getString(R.string.diary_item_unknown)
            SnackSpec(resources.getString(R.string.meal_edit_snack_deleted, name), undoLabel, onAction = onUndo)
        }

        is MealUndo.Copied -> {
            // The date of the copy is named, so "tomorrow" is never ambiguous around midnight.
            val date = dateText(resources, target, target)
            SnackSpec(
                resources.getString(R.string.meal_edit_snack_copied, date),
                undoLabel,
                confirmed = true,
                onAction = onUndo,
            )
        }

        is MealUndo.Moved -> {
            val message =
                toSlotName?.let { resources.getString(R.string.meal_edit_snack_moved, it.lowercase(Russian)) }
                    ?: resources.getString(R.string.meal_edit_snack_moved_generic)
            SnackSpec(message, undoLabel, onAction = onUndo)
        }
    }
}
