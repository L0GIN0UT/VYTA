package app.vyta.ui.diary

import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.NormEvent

/**
 * Where the diary leads; the screen maps these to the navigator, previews and tests pass no-ops. A photo draft
 * leads to the same place as the photo action ([onPhoto]) until the photo feature has a review screen.
 * [onCopyDay] opens the date picker of "Копировать день…".
 */
@Suppress("LongParameterList") // one entry per place the diary can go
class DiaryNavigation(
    val onSearch: () -> Unit,
    val onScan: () -> Unit,
    val onPhoto: () -> Unit,
    val onWeight: () -> Unit,
    val onEditMeal: (slotKey: String) -> Unit,
    val onAddToMeal: (slotKey: String) -> Unit,
    val onCopyDay: () -> Unit,
) {
    companion object {
        val None = DiaryNavigation({}, {}, {}, {}, {}, {}, {})
    }
}

/**
 * The new-norm card of the diary: [proposal] is non-null only for a proposal on today's page (the rule of
 * `diaryProposal`); quiet states of the norm are the progress screen's business.
 */
class DiaryNormSlot(
    val proposal: NormCardUi.Proposal?,
    val accepting: Boolean,
    val onEvent: (NormEvent) -> Unit,
    val onEditGoal: () -> Unit,
) {
    companion object {
        val None = DiaryNormSlot(null, false, {}, {})
    }
}
