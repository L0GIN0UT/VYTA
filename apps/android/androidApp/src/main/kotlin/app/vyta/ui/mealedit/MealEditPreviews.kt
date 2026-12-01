@file:Suppress("MagicNumber", "LongParameterList", "TooManyFunctions") // sample data of previews is literal by nature

package app.vyta.ui.mealedit

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
    invalidValue: Double? = null,
): MealEditItem {
    val household = quantity as? ItemQuantity.Household
    return MealEditItem(
        item = DiaryItem(id, name, quantity, Nutrients(kcal, 8.0, 3.0, 40.0)),
        canDecrement = canDecrement,
        canIncrement = canIncrement,
        minValue = if (household != null) 0.5 else 1.0,
        maxValue = if (household != null) 40.0 else 5000.0,
        invalidValue = invalidValue,
    )
}

private fun state(
    items: List<MealEditItem>,
    movingEntryId: String? = null,
    showDetails: Boolean = false,
    date: LocalDate = Day,
    remainingKcal: Int? = 1244,
) = MealEditUiState(
    date = date,
    slotKey = "breakfast",
    loaded = true,
    slotName = "Завтрак",
    items = items,
    sums = MacroSums.of(items.map { it.item }),
    firstMinute = 520,
    moveTargets =
        listOf(
            SlotChoice("lunch", "Обед", kcal = 486, isEmpty = false),
            SlotChoice("dinner", "Ужин"),
            SlotChoice("snack", "Перекус"),
        ),
    movingEntryId = movingEntryId,
    details = DetailSums.of(items.map { it.item }),
    showDetails = showDetails,
    today = Day,
    remainingKcal = remainingKcal,
    dayKcal = 2000 - (remainingKcal ?: 0),
)

private val Oats = row("1", "Овсянка на молоке", ItemQuantity.Mass(250.0), 245.0)
private val Banana = row("2", "Банан", ItemQuantity.Household("u", "шт", 1.0, 120.0), 107.0)
private val Coffee = row("3", "Кофе с молоком", ItemQuantity.Mass(200.0), 68.0)
private val Regular = listOf(Oats, Banana, Coffee)

@Composable
private fun Preview(state: MealEditUiState, snack: String? = null) {
    val host = remember { SnackbarHostState() }
    if (snack != null) {
        LaunchedEffect(snack) {
            host.showSnackbar(message = snack, actionLabel = "Отменить", duration = SnackbarDuration.Indefinite)
        }
    }
    VytaTheme {
        MealEditContent(state, host, onEvent = {}, navigation = MealEditNavigation.None)
    }
}

@MealEditSizes
@Composable
private fun MealEditPreview() = Preview(state(Regular))

@VytaPreviews
@Composable
private fun MealEditMovePreview() = Preview(state(Regular, movingEntryId = "1"))

@VytaPreviews
@Composable
private fun MealEditEmptyPreview() = Preview(state(emptyList()))

/** A typed value outside the allowed range: shown as typed, unsaved, the footer says what to fix. */
@MealEditSizes
@Composable
private fun MealEditRangePreview() =
    Preview(
        state(
            listOf(
                row("1", "Овсянка на молоке", ItemQuantity.Mass(250.0), 245.0, invalidValue = 5200.0),
                Banana,
                Coffee,
            ),
        ),
    )

@VytaPreviews
@Composable
private fun MealEditDeletedPreview() = Preview(state(listOf(Oats, Coffee), remainingKcal = 1351), "Удалено: Банан")

@VytaPreviews
@Composable
private fun MealEditMovedPreview() = Preview(state(listOf(Banana, Coffee), remainingKcal = 1421), "Перенесено в обед")

@VytaPreviews
@Composable
private fun MealEditCopiedPreview() = Preview(state(Regular), "Скопировано на 30 ноября")

/** Details on. */
@VytaPreviews
@Composable
private fun MealEditDetailsPreview() = Preview(state(Regular, showDetails = true))

/** Over the plan, and an earlier day: the footer names the day's total instead of what is left. */
@VytaPreviews
@Composable
private fun MealEditOverPreview() = Preview(state(Regular, remainingKcal = -120))

@VytaPreviews
@Composable
private fun MealEditPastDayPreview() = Preview(state(Regular, date = LocalDate(2026, 11, 28)))

/** Before the meal is loaded the header says nothing about energy. */
@VytaPreviews
@Composable
private fun MealEditLoadingPreview() = Preview(MealEditUiState(Day, "breakfast"))

/** Limits of the steppers and names that do not fit two lines. */
@MealEditSizes
@Composable
private fun MealEditWorstCasePreview() =
    Preview(
        state(
            listOf(
                row(
                    "1",
                    "Хлопья овсяные цельнозерновые «Геркулес Экстра» на молоке 3,2% с мёдом и грецкими орехами",
                    ItemQuantity.Mass(5000.0),
                    9876.0,
                    canIncrement = false,
                ),
                row(
                    "2",
                    "Банан сорта Кавендиш, очень спелый, с тёмными пятнами",
                    ItemQuantity.Household("u", "ч. л.", 0.5, 5.0),
                    12.0,
                    canDecrement = false,
                ),
                row("3", null, ItemQuantity.Mass(200.0), 68.0),
            ),
            remainingKcal = 12_345,
        ),
    )
