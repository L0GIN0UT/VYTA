package app.vyta.ui.progress

import app.vyta.shared.presentation.progress.ProgressRange
import app.vyta.shared.presentation.progress.ProgressTable
import kotlinx.datetime.LocalDate

/** Test tags of the progress screen and its weigh-in sheet; tests find nodes by these, never by Russian copy. */
object ProgressTags {
    const val SCREEN = "progress_screen"
    const val WEIGHT_CARD = "progress_weight_card"
    const val WEIGHT_HERO = "progress_weight_hero"
    const val WEIGH_IN_BUTTON = "progress_weigh_in"
    const val WEIGHT_EMPTY = "progress_weight_empty"
    const val WEIGHT_EMPTY_BUTTON = "progress_weight_empty_button"
    const val WEIGHT_CHART = "progress_weight_chart"
    const val WEIGHT_CHANGE = "progress_weight_change"
    const val WEIGHT_NOTE = "progress_weight_note"
    const val INTAKE_CARD = "progress_intake_card"
    const val INTAKE_CHART = "progress_intake_chart"
    const val INTAKE_EMPTY = "progress_intake_empty"
    const val WEIGHT_TABLE = "progress_weight_table"
    const val INTAKE_TABLE = "progress_intake_table"
    const val HISTORY = "progress_history"
    const val HISTORY_ALL = "progress_history_all"

    fun range(range: ProgressRange) = "progress_range_${range.name.lowercase()}"

    fun tableToggle(table: ProgressTable) = "progress_table_toggle_${table.name.lowercase()}"

    fun tableMore(table: String) = "${table}_more"

    fun tableLess(table: String) = "${table}_less"

    fun tableRow(table: String, index: Int) = "${table}_row_$index"

    fun historyRow(date: LocalDate) = "progress_history_$date"
}

/** Test tags of the weigh-in sheet. */
object WeighInTags {
    const val SHEET = "weigh_in_sheet"
    const val DATE_TODAY = "weigh_in_today"
    const val DATE_YESTERDAY = "weigh_in_yesterday"
    const val DATE_OTHER = "weigh_in_other"
    const val DATE_FIXED = "weigh_in_date_fixed"
    const val STEPPER = "weigh_in_stepper"
    const val CONSEQUENCE = "weigh_in_consequence"
    const val SECONDARY = "weigh_in_secondary"
    const val SAVE = "weigh_in_save"
    const val DELETE = "weigh_in_delete"
    const val JUMP = "weigh_in_jump"
    const val JUMP_CONFIRM = "weigh_in_jump_confirm"
    const val JUMP_FIX = "weigh_in_jump_fix"
    const val ERROR = "weigh_in_error"
}
