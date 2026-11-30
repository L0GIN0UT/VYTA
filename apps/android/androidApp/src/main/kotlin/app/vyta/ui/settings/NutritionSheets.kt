@file:Suppress("MatchingDeclarationName") // the screen's test tags sit beside it

package app.vyta.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.profile.ProteinEffect
import app.vyta.shared.presentation.profile.ProteinSheetEvent
import app.vyta.shared.presentation.profile.ProteinSheetUiState
import app.vyta.shared.presentation.profile.ProteinSheetViewModel
import app.vyta.shared.presentation.profile.SheetEffect
import app.vyta.shared.presentation.profile.WaterSheetEvent
import app.vyta.shared.presentation.profile.WaterSheetUiState
import app.vyta.shared.presentation.profile.WaterSheetViewModel
import app.vyta.shared.settings.WaterGoal
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.profile.ResumedEffects
import app.vyta.ui.profile.formatDayMonth
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import org.koin.compose.viewmodel.koinViewModel

object SheetTags {
    const val PROTEIN_LESS = "protein_less"
    const val PROTEIN_MORE = "protein_more"
    const val SHEET_SAVE = "sheet_save"
    const val SHEET_CANCEL = "sheet_cancel"
    const val WATER_LESS = "water_less"
    const val WATER_MORE = "water_more"
}

private const val ML_PER_LITRE = 1000.0

// The widest the water goal gets (5 l with two decimals): the number slot of the stepper is this wide.
private const val WATER_VALUE_SLOT = "5,00"

@Composable
fun ProteinSheetRoot(onDismiss: () -> Unit) {
    val viewModel = koinViewModel<ProteinSheetViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onDismiss)
    SheetHost(onDismiss = onDismiss) { dismiss ->
        ResumedEffects(viewModel.effects) { if (it == SheetEffect.Close) dismiss() }
        ProteinSheetContent(state, viewModel::onEvent, onCancel = { close() })
    }
}

@Composable
fun ProteinSheetContent(
    state: ProteinSheetUiState,
    onEvent: (ProteinSheetEvent) -> Unit,
    onCancel: () -> Unit,
) {
    val value = NumberFormat.decimal(state.tenths / TENTH, 1)
    SheetTitle(stringResource(R.string.protein_title))
    val weight = formatWeight(state.weightKg)
    val day = state.weightRecordedOn?.let { formatDayMonth(it, withYear = false) }.orEmpty()
    Caption(stringResource(R.string.protein_caption, weight, day))
    VytaStepper(
        label = stringResource(R.string.protein_title),
        valueText = value,
        unit = stringResource(R.string.protein_unit),
        decrementDescription = stringResource(R.string.protein_less),
        incrementDescription = stringResource(R.string.protein_more),
        onDecrement = { onEvent(ProteinSheetEvent.Less) },
        onIncrement = { onEvent(ProteinSheetEvent.More) },
        rangeInfo =
            ProgressBarRangeInfo(
                state.tenths.toFloat(),
                ProteinSheetUiState.MIN_TENTHS.toFloat()..ProteinSheetUiState.MAX_TENTHS.toFloat(),
            ),
        canDecrement = state.canDecrease,
        canIncrement = state.canIncrease,
        modifier = Modifier.fillMaxWidth(),
    )
    Caption(stringResource(R.string.protein_range))
    state.effect?.let { EffectCard(it, state.changed) }
    VytaPrimaryButton(
        text =
            if (state.changed) {
                stringResource(R.string.protein_cta, value)
            } else {
                stringResource(R.string.settings_no_change)
            },
        onClick = { onEvent(ProteinSheetEvent.Save) },
        enabled = state.canSave,
        modifier = Modifier.fillMaxWidth().testTag(SheetTags.SHEET_SAVE),
    )
    VytaTextButton(
        text = stringResource(R.string.settings_cancel),
        onClick = onCancel,
        modifier = Modifier.fillMaxWidth().testTag(SheetTags.SHEET_CANCEL),
    )
}

@Composable
private fun EffectCard(effect: ProteinEffect, changed: Boolean) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .padding(VytaSpacing.L),
    ) {
        Text(
            text = stringResource(R.string.protein_effect_head, effect.proteinG, effect.fatG, effect.carbG),
            style = MaterialTheme.typography.titleSmall,
            color = colors.ink,
        )
        Text(
            text =
                if (changed) {
                    stringResource(
                        R.string.protein_effect_change,
                        signed(effect.deltaProteinG),
                        signed(effect.deltaCarbG),
                        NumberFormat.integer(effect.kcal),
                    )
                } else {
                    stringResource(R.string.protein_effect_same)
                },
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
        )
    }
}

private fun signed(grams: Int): String = (if (grams >= 0) "+" else "−") + kotlin.math.abs(grams)

@Composable
fun WaterSheetRoot(onDismiss: () -> Unit) {
    val viewModel = koinViewModel<WaterSheetViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onDismiss)
    SheetHost(onDismiss = onDismiss) { dismiss ->
        ResumedEffects(viewModel.effects) { if (it == SheetEffect.Close) dismiss() }
        WaterSheetContent(state, viewModel::onEvent, onCancel = { close() })
    }
}

@Composable
fun WaterSheetContent(
    state: WaterSheetUiState,
    onEvent: (WaterSheetEvent) -> Unit,
    onCancel: () -> Unit,
) {
    val litres = litresText(state.goalMl)
    SheetTitle(stringResource(R.string.water_title))
    Caption(stringResource(R.string.water_caption))
    VytaStepper(
        label = stringResource(R.string.water_title),
        valueText = litres,
        unit = stringResource(R.string.water_unit),
        decrementDescription = stringResource(R.string.water_less),
        incrementDescription = stringResource(R.string.water_more),
        onDecrement = { onEvent(WaterSheetEvent.Less) },
        onIncrement = { onEvent(WaterSheetEvent.More) },
        rangeInfo =
            ProgressBarRangeInfo(
                state.goalMl.toFloat(),
                WaterGoal.MIN_ML.toFloat()..WaterGoal.MAX_ML.toFloat(),
            ),
        canDecrement = state.canDecrease,
        canIncrement = state.canIncrease,
        valueSlot = WATER_VALUE_SLOT,
        modifier = Modifier.fillMaxWidth(),
    )
    Caption(stringResource(R.string.water_range))
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(
                    VytaShapes.Control,
                ).background(VytaTheme.colors.surf2)
                .padding(VytaSpacing.L),
    ) {
        Text(
            text = pluralStringResource(R.plurals.water_effect_head, state.glasses, state.glasses),
            style = MaterialTheme.typography.titleSmall,
            color = VytaTheme.colors.ink,
        )
        Caption(stringResource(R.string.water_effect_body))
    }
    VytaPrimaryButton(
        text =
            if (state.changed) {
                stringResource(R.string.water_cta, litres)
            } else {
                stringResource(R.string.settings_no_change)
            },
        onClick = { onEvent(WaterSheetEvent.Save) },
        enabled = state.changed,
        modifier = Modifier.fillMaxWidth().testTag(SheetTags.SHEET_SAVE),
    )
    VytaTextButton(
        text = stringResource(R.string.settings_cancel),
        onClick = onCancel,
        modifier = Modifier.fillMaxWidth().testTag(SheetTags.SHEET_CANCEL),
    )
}

/** "2", "2,5", "2,25": litres without trailing zeros. */
fun litresText(ml: Int): String =
    NumberFormat.decimal(ml / ML_PER_LITRE, 2).let { if (it.contains(',')) it.trimEnd('0').trimEnd(',') else it }

private const val TENTH = 10.0

@Suppress("MagicNumber") // sample data of the previews
@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ProteinSheetPreview() {
    SheetPreviewFrame {
        ProteinSheetContent(
            ProteinSheetUiState(
                loading = false,
                tenths = 19,
                currentTenths = 18,
                weightKg = 78.4,
                weightRecordedOn = kotlinx.datetime.LocalDate(2026, 11, 29),
                effect = ProteinEffect(149, 63, 247, 2150, 8, -8),
            ),
            onEvent = {},
            onCancel = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun WaterSheetPreview() {
    SheetPreviewFrame {
        WaterSheetContent(
            WaterSheetUiState(loading = false, goalMl = 2250, currentMl = 2000),
            onEvent = {},
            onCancel = {},
        )
    }
}
