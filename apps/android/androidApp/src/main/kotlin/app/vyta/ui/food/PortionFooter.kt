package app.vyta.ui.food

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.LoggingDay
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.onboarding.dayMonthText
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/** From this font scale the pinned footer is only the button: its error and remainder live elsewhere. */
internal const val COMPACT_FOOTER_FONT_SCALE = 1.75f

/**
 * What the button will do and what it leaves behind (ux-decisions 7, 13): the day's remainder after this portion, then
 * "Записать в обед — 312 ккал" (with the date when it is not today). Shared by the card and the scanner sheet.
 */
@Composable
internal fun PortionFooter(
    state: ProductCardUiState.Ready,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalDensity.current.fontScale >= COMPACT_FOOTER_FONT_SCALE
    val preview = state.preview
    val slot = state.slots.firstOrNull { it.key == state.slotKey }
    val kcal = preview?.let { NumberFormat.integer(it.kcalRounded) } ?: "—"
    val day = state.loggingDay?.let { dayMonthText(it.date) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // At a very large font the pinned footer would eat the screen: the remainder moves into the button.
        val remaining = remainingText(state)
        if (!compact) {
            remaining?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag(FoodTags.PRODUCT_REMAINING),
                )
            }
        }
        VytaPrimaryButton(
            text =
                when {
                    state.saving -> stringResource(R.string.product_saving)

                    // At a large font the consequence is the button's smaller second line and names the day.
                    compact && remaining != null -> recordButtonText(slot, kcal, null)

                    else -> recordButtonText(slot, kcal, day)
                },
            detail = remaining.takeIf { compact && !state.saving },
            onClick = onSave,
            enabled = preview != null && !state.saving,
            disabledReason = if (preview == null) stringResource(R.string.product_record_disabled) else null,
            modifier = Modifier.fillMaxWidth().testTag(FoodTags.PRODUCT_RECORD),
        )
    }
}

/** "после записи останется 1 418 ккал"; for another day the day is named: "28 ноября будет на 90 ккал больше нормы". */
@Composable
private fun remainingText(state: ProductCardUiState.Ready): String? {
    val remaining = state.remainingAfterKcal ?: return null
    val left = NumberFormat.integer(remaining)
    val over = NumberFormat.integer(-remaining)
    val day: LoggingDay? = state.loggingDay
    return when {
        day == null && remaining >= 0 -> stringResource(R.string.product_remaining_after, left)
        day == null -> stringResource(R.string.product_over_after, over)
        remaining >= 0 -> stringResource(R.string.product_remaining_day, dayMonthText(day.date), left)
        else -> stringResource(R.string.product_over_day, dayMonthText(day.date), over)
    }
}
