@file:Suppress("MagicNumber", "LongParameterList", "TooManyFunctions") // sample data of previews is literal by nature

package app.vyta.ui.diary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.vyta.shared.diary.DayPlan
import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.DraftPhase
import app.vyta.shared.diary.DraftView
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.MacroSums
import app.vyta.shared.diary.MealView
import app.vyta.shared.diary.WeekAverage
import app.vyta.shared.food.Nutrients
import app.vyta.shared.format.DayProgress
import app.vyta.shared.presentation.diary.DiarySyncBanner
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.ui.preview.PhoneThemePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

// Previews of every state of the diary. Data is built here, not in the ViewModel, so a preview shows exactly one
// state; the "worst case" previews carry the long names and big numbers a real day can have.

private val Today = LocalDate(2026, 11, 29)
private val Plan = DayPlan(kcal = 2150, proteinG = 141, fatG = 63, carbG = 255)

private fun item(
    id: String,
    name: String?,
    grams: Double,
    kcal: Double,
    protein: Double = 0.0,
) = DiaryItem(id, name, ItemQuantity.Mass(grams), Nutrients(kcal, protein, 0.0, 0.0))

private fun unitItem(
    id: String,
    name: String,
    quantity: Double,
    unitName: String,
    kcal: Double,
) = DiaryItem(id, name, ItemQuantity.Household("u-$id", unitName, quantity, 120.0), Nutrients(kcal, 1.0, 0.0, 20.0))

private fun meal(
    key: String,
    name: String,
    usual: Int,
    items: List<DiaryItem> = emptyList(),
    first: Int? = null,
    draft: DraftView? = null,
    yesterday: List<DiaryItem> = emptyList(),
) = MealView(key, name, usual, first, items, draft, yesterday)

private val Breakfast =
    meal(
        "breakfast",
        "Завтрак",
        480,
        listOf(
            item("1", "Овсянка на молоке", 250.0, 245.0, 8.0),
            unitItem("2", "Банан", 1.0, "шт", 107.0),
            item("3", "Кофе с молоком", 200.0, 68.0, 3.0),
        ),
        first = 520,
    )

private fun day(
    meals: List<MealView>,
    eaten: MacroSums,
    plan: DayPlan? = Plan,
    isToday: Boolean = true,
    water: Int = 0,
    week: WeekAverage? = null,
    proteinLeft: Int? = null,
): DiaryDayView {
    val draftKcal = meals.sumOf { it.draft?.kcal ?: 0 }
    return DiaryDayView(
        date = if (isToday) Today else LocalDate(2026, 11, 28),
        isToday = isToday,
        meals = meals,
        eaten = eaten,
        plan = plan,
        progress = DayProgress.of(plan?.kcal ?: 0, eaten.kcalRounded, draftKcal),
        waterMl = water,
        waterGoalMl = DiaryDayView.DEFAULT_WATER_GOAL_ML,
        weekAverage = week,
        proteinLeftG = proteinLeft,
    )
}

private val Empty = MacroSums(0.0, 0.0, 0.0, 0.0)

private val YesterdayDinner = listOf(item("y1", "Творог 5%", 200.0, 242.0), unitItem("y2", "Яблоко", 1.0, "шт", 62.0))

private fun morning() =
    day(
        listOf(
            meal(
                "breakfast",
                "Завтрак",
                520,
                yesterday = listOf(item("y0", "Овсянка", 250.0, 245.0), unitItem("y3", "Банан", 1.0, "шт", 107.0)),
            ),
            meal("lunch", "Обед", 780),
            meal("dinner", "Ужин", 1170, yesterday = YesterdayDinner),
            meal("snack", "Перекус", 960),
        ),
        Empty,
    )

private val ReadyDraft =
    DraftView(
        DraftPhase.READY,
        490,
        listOf(item("d1", "Гречка", 150.0, 200.0), item("d2", "Курица", 140.0, 250.0), item("d3", null, 5.0, 40.0)),
    )

private fun midDay(draft: DraftView? = ReadyDraft) =
    day(
        listOf(
            Breakfast,
            meal("lunch", "Обед", 780, draft = draft, first = 795),
            meal("dinner", "Ужин", 1170, yesterday = YesterdayDinner),
            meal("snack", "Перекус", 960),
        ),
        MacroSums(420.0, 15.4, 11.0, 68.0),
        water = 1250,
        proteinLeft = 79,
    )

private fun over() =
    day(
        listOf(
            Breakfast,
            meal("lunch", "Обед", 780, listOf(item("l1", "Паста с курицей", 300.0, 486.0)), first = 800),
            meal("snack", "Перекус", 960, listOf(item("s1", "Шоколад", 50.0, 274.0)), first = 1000),
            meal("dinner", "Ужин", 1170, listOf(item("n1", "Пицца", 400.0, 1200.0)), first = 1210),
        ),
        MacroSums(2380.0, 128.0, 94.0, 268.0),
        isToday = false,
        week = WeekAverage(2090, 5),
    ).copy(isPast = true)

/** Long names, five-digit kcal and a three-line plan: what a real day can do to the layout. */
private fun worstCase() =
    day(
        listOf(
            meal(
                "breakfast",
                "Второй завтрак перед тренировкой",
                480,
                listOf(
                    item(
                        "w1",
                        "Творожная масса глазированная в шоколаде с ванилью и кусочками фруктов",
                        1800.0,
                        9876.0,
                    ),
                    unitItem("w2", "Хлебцы цельнозерновые с отрубями", 12.5, "шт", 410.0),
                    item("w3", null, 5.0, 12.0),
                ),
                first = 480,
            ),
            meal("lunch", "Обед", 780, draft = DraftView(DraftPhase.RECOGNIZING, 0, emptyList())),
            meal(
                "dinner",
                "Ужин",
                1170,
                yesterday =
                    YesterdayDinner + item("y9", "Салат овощной с оливковым маслом", 300.0, 150.0),
            ),
        ),
        MacroSums(12_480.0, 1024.0, 640.0, 1530.0),
        plan = DayPlan(12_150, 1141, 463, 1255),
        water = 4750,
    )

@Composable
private fun Preview(
    day: DiaryDayView?,
    banner: DiarySyncBanner = DiarySyncBanner.None,
    showDetails: Boolean = false,
    minuteOfDay: Int = MIDDAY_MINUTE,
) {
    val state = remember(day, banner, showDetails) { DiaryUiState(day?.date ?: Today, Today, day, banner, showDetails) }
    VytaTheme {
        DiaryContent(
            state,
            remember { SnackbarHostState() },
            onEvent = {},
            navigation = DiaryNavigation.None,
            minuteOfDay = minuteOfDay,
        )
    }
}

private const val MIDDAY_MINUTE = 12 * 60
private const val EVENING_MINUTE = 19 * 60

@PhoneThemePreviews
@Composable
private fun DiaryMorningPreview() = Preview(morning())

@PhoneThemePreviews
@Composable
private fun DiaryMidDayPreview() = Preview(midDay())

/** Evening, everything eaten: the quiet "close the day" row and the protein hint show up. */
@PhoneThemePreviews
@Composable
private fun DiaryEveningClosePreview() = Preview(midDay(null), minuteOfDay = EVENING_MINUTE)

/** The user closed the day: the row says so and offers to reopen. */
@PhoneThemePreviews
@Composable
private fun DiaryClosedDayPreview() = Preview(midDay(null).copy(completed = true), minuteOfDay = EVENING_MINUTE)

/** Offline without a draft: one calm status line. */
@PhoneThemePreviews
@Composable
private fun DiaryOfflinePreview() = Preview(midDay(null), DiarySyncBanner.Offline)

@PhoneThemePreviews
@Composable
private fun DiaryProcessingOfflinePreview() =
    Preview(midDay(DraftView(DraftPhase.RECOGNIZING, 0, emptyList())), DiarySyncBanner.Offline)

/** A closed past day under the norm: "Съедено X из N, на Y меньше нормы". */
@PhoneThemePreviews
@Composable
private fun DiaryPastDayPreview() =
    Preview(
        day(
            listOf(Breakfast, meal("lunch", "Обед", 780, listOf(item("l1", "Паста с курицей", 300.0, 486.0)))),
            MacroSums(1700.0, 90.0, 60.0, 200.0),
            isToday = false,
        ).copy(isPast = true, completed = true),
    )

@PhoneThemePreviews
@Composable
private fun DiaryOverPastDayPreview() = Preview(over())

@PhoneThemePreviews
@Composable
private fun DiaryUnsentPreview() = Preview(midDay(null), DiarySyncBanner.Unsent(3))

@PhoneThemePreviews
@Composable
private fun DiaryFailedPreview() = Preview(midDay(null), DiarySyncBanner.Failed(3))

@PhoneThemePreviews
@Composable
private fun DiaryWorstCasePreview() = Preview(worstCase(), DiarySyncBanner.Unsent(12))

@PhoneThemePreviews
@Composable
private fun DiaryLoadingPreview() = Preview(null)

@PhoneThemePreviews
@Composable
private fun DiaryDetailsPreview() = Preview(midDay(null), showDetails = true)

/** The slim summary shown over the list once the hero has scrolled away: within plan, over plan, no plan. */
@PhoneThemePreviews
@Composable
private fun DiaryScrolledPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            listOf(midDay(), over(), day(listOf(Breakfast), MacroSums(420.0, 15.0, 11.0, 68.0), plan = null)).forEach {
                CompactSummary(it, DiaryUiState(it.date, Today, it), onClick = {})
            }
        }
    }
}

/** On tomorrow the "next day" arrow is dimmed, and "Сегодня" brings the user back. */
@PhoneThemePreviews
@Composable
private fun DiaryTomorrowPreview() {
    val tomorrow = LocalDate(2026, 11, 30)
    val state = DiaryUiState(tomorrow, Today, morning().copy(date = tomorrow, isToday = false))
    VytaTheme {
        DiaryContent(state, remember { SnackbarHostState() }, onEvent = {}, navigation = DiaryNavigation.None)
    }
}
