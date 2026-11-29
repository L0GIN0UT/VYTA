@file:Suppress("MagicNumber", "LongParameterList") // sample data of previews is literal by nature

package app.vyta.ui.mealedit

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.vyta.shared.diary.DetailSums
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.MacroSums
import app.vyta.shared.food.Nutrients
import app.vyta.shared.presentation.diary.MealEditItem
import app.vyta.shared.presentation.diary.MealEditUiState
import app.vyta.shared.presentation.diary.SlotChoice
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

private val Day = LocalDate(2026, 11, 29)

private fun row(
    id: String,
    name: String?,
    quantity: ItemQuantity,
    kcal: Double,
    canDecrement: Boolean = true,
    canIncrement: Boolean = true,
): MealEditItem {
    val household = quantity as? ItemQuantity.Household
    return MealEditItem(
        item = DiaryItem(id, name, quantity, Nutrients(kcal, 8.0, 3.0, 40.0)),
        canDecrement = canDecrement,
        canIncrement = canIncrement,
        minValue = if (household != null) 0.5 else 1.0,
        maxValue = if (household != null) 40.0 else 5000.0,
    )
}

private fun state(
    items: List<MealEditItem>,
    movingEntryId: String? = null,
    showDetails: Boolean = false,
    rangeHintEntryId: String? = null,
) = MealEditUiState(
    date = Day,
    slotKey = "breakfast",
    loaded = true,
    slotName = "Завтрак",
    items = items,
    sums = MacroSums.of(items.map { it.item }),
    firstMinute = 520,
    moveTargets = listOf(SlotChoice("lunch", "Обед"), SlotChoice("dinner", "Ужин"), SlotChoice("snack", "Перекус")),
    movingEntryId = movingEntryId,
    details = DetailSums.of(items.map { it.item }),
    showDetails = showDetails,
    canCopyToTomorrow = items.isNotEmpty(),
    rangeHintEntryId = rangeHintEntryId,
)

private val Regular =
    listOf(
        row("1", "Овсянка на молоке", ItemQuantity.Mass(250.0), 245.0),
        row("2", "Банан", ItemQuantity.Household("u", "шт", 1.0, 120.0), 107.0),
        row("3", "Кофе с молоком", ItemQuantity.Mass(200.0), 68.0),
    )

@Composable
private fun Preview(state: MealEditUiState) {
    VytaTheme {
        MealEditContent(state, remember { SnackbarHostState() }, onEvent = {}, navigation = MealEditNavigation.None)
    }
}

@VytaPreviews
@Composable
private fun MealEditPreview() = Preview(state(Regular))

@VytaPreviews
@Composable
private fun MealEditMovePreview() = Preview(state(Regular, movingEntryId = "1"))

@VytaPreviews
@Composable
private fun MealEditEmptyPreview() = Preview(state(emptyList()))

/** Details on, and a typed value that was clamped: the row says what is allowed. */
@VytaPreviews
@Composable
private fun MealEditDetailsPreview() = Preview(state(Regular, showDetails = true, rangeHintEntryId = "1"))

/** Before the meal is loaded the header says nothing about energy. */
@VytaPreviews
@Composable
private fun MealEditLoadingPreview() = Preview(MealEditUiState(Day, "breakfast"))

/** Limits of the steppers and a name that does not fit one line. */
@VytaPreviews
@Composable
private fun MealEditWorstCasePreview() =
    Preview(
        state(
            listOf(
                row(
                    "1",
                    "Творожная масса глазированная в шоколаде с ванилью и кусочками фруктов",
                    ItemQuantity.Mass(5000.0),
                    9876.0,
                    canIncrement = false,
                ),
                row("2", null, ItemQuantity.Household("u", "ч. л.", 0.5, 5.0), 12.0, canDecrement = false),
            ),
        ),
    )
