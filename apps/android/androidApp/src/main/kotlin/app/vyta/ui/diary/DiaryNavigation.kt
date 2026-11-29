package app.vyta.ui.diary

/**
 * Where the diary leads; the screen maps these to the navigator, previews and tests pass no-ops. A photo draft
 * leads to the same place as the photo action ([onPhoto]) until the photo feature has a review screen.
 * [onAddNow] opens the search for the meal of this time of day (the protein hint's action).
 */
@Suppress("LongParameterList") // one entry per place the diary can go
class DiaryNavigation(
    val onSearch: () -> Unit,
    val onScan: () -> Unit,
    val onPhoto: () -> Unit,
    val onWeight: () -> Unit,
    val onEditMeal: (slotKey: String) -> Unit,
    val onAddToMeal: (slotKey: String) -> Unit,
    val onAddNow: () -> Unit,
) {
    companion object {
        val None = DiaryNavigation({}, {}, {}, {}, {}, {}, {})
    }
}
