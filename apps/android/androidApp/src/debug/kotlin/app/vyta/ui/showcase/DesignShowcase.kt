package app.vyta.ui.showcase

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerAction
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaButtonSize
import app.vyta.ui.components.VytaChip
import app.vyta.ui.components.VytaChipRow
import app.vyta.ui.components.VytaConfirmDialogContent
import app.vyta.ui.components.VytaDayProgress
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.components.VytaDialogSending
import app.vyta.ui.components.VytaDock
import app.vyta.ui.components.VytaDraftChip
import app.vyta.ui.components.VytaDraftItem
import app.vyta.ui.components.VytaDraftMealCard
import app.vyta.ui.components.VytaDraftState
import app.vyta.ui.components.VytaEmptyMealCard
import app.vyta.ui.components.VytaHeroNumber
import app.vyta.ui.components.VytaMacro
import app.vyta.ui.components.VytaMacroRow
import app.vyta.ui.components.VytaMealCard
import app.vyta.ui.components.VytaMealLine
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPasswordToggle
import app.vyta.ui.components.VytaPendingMeal
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioChipRow
import app.vyta.ui.components.VytaRepeatAction
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.components.VytaSheetBody
import app.vyta.ui.components.VytaSheetHandle
import app.vyta.ui.components.VytaStepProgress
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.components.macroDescription
import app.vyta.ui.components.spokenKcal
import app.vyta.ui.components.vytaHatch
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val FontScales = listOf(1f, 1.3f, 2f)
private const val WEIGHT_STEP = 0.1f
private const val GRAM_STEP = 10f
private const val START_WEIGHT = 78.4f
private const val START_GRAMS = 250f
private const val MAX_WEIGHT = 300f
private const val MAX_GRAMS = 10_000f
private const val PERCENT = 100
private const val BREAKFAST_KCAL = 420
private val SwatchHeight = 24.dp

/** Debug-only gallery of every design-system token and component, with theme and font-scale switches. */
@Composable
fun DesignShowcase() {
    var dark by rememberSaveable { mutableStateOf(false) }
    var scaleIndex by rememberSaveable { mutableIntStateOf(0) }
    var unit by rememberSaveable { mutableIntStateOf(0) }
    var weight by rememberSaveable { mutableFloatStateOf(START_WEIGHT) }
    var grams by rememberSaveable { mutableFloatStateOf(START_GRAMS) }
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density, FontScales[scaleIndex])) {
        VytaTheme(darkTheme = dark) {
            val colors = VytaTheme.colors
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(colors.bg)
                        .safeDrawingPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(VytaSpacing.Screen),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
            ) {
                Text(
                    stringResource(R.string.showcase_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.ink,
                )
                Section(R.string.showcase_section_settings) {
                    VytaRadioChipRow(label = stringResource(R.string.showcase_section_settings)) {
                        VytaRadioChip(stringResource(R.string.showcase_light), !dark, onClick = { dark = false })
                        VytaRadioChip(stringResource(R.string.showcase_dark), dark, onClick = { dark = true })
                    }
                    VytaRadioChipRow(label = stringResource(R.string.showcase_scale_label)) {
                        FontScales.forEachIndexed { i, s ->
                            VytaRadioChip("${(s * PERCENT).toInt()}%", scaleIndex == i, onClick = { scaleIndex = i })
                        }
                    }
                }
                Section(R.string.showcase_section_buttons) {
                    VytaPrimaryButton(stringResource(R.string.showcase_action), {}, Modifier.fillMaxWidth())
                    VytaPrimaryButton(
                        stringResource(R.string.showcase_action),
                        {},
                        Modifier.fillMaxWidth(),
                        enabled = false,
                    )
                    VytaSecondaryButton(
                        text = stringResource(R.string.showcase_photo),
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                        size = VytaButtonSize.Dock,
                        leadingIcon = R.drawable.ic_ph_camera,
                    )
                    VytaOutlineButton(
                        text = stringResource(R.string.showcase_search),
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = R.drawable.ic_ph_magnifying_glass,
                    )
                }
                Section(R.string.showcase_section_stepper) {
                    VytaStepper(
                        label = stringResource(R.string.showcase_weight_label),
                        valueText = NumberFormat.decimal(weight.toDouble(), 1),
                        unit = stringResource(R.string.showcase_kg),
                        decrementDescription = stringResource(R.string.showcase_less_weight),
                        incrementDescription = stringResource(R.string.showcase_more_weight),
                        onDecrement = { weight -= WEIGHT_STEP },
                        onIncrement = { weight += WEIGHT_STEP },
                        rangeInfo = ProgressBarRangeInfo(weight, 0f..MAX_WEIGHT),
                    )
                    VytaStepper(
                        label = stringResource(R.string.showcase_grams_label),
                        valueText = NumberFormat.integer(grams.toInt()),
                        unit = stringResource(R.string.showcase_unit_g),
                        decrementDescription = stringResource(R.string.showcase_less_grams),
                        incrementDescription = stringResource(R.string.showcase_more_grams),
                        onDecrement = { grams = (grams - GRAM_STEP).coerceAtLeast(0f) },
                        onIncrement = { grams += GRAM_STEP },
                        rangeInfo = ProgressBarRangeInfo(grams, 0f..MAX_GRAMS),
                        size = VytaStepperSize.Compact,
                        typing =
                            VytaStepperTyping(
                                min = 0.0,
                                max = MAX_GRAMS.toDouble(),
                                onValue = { grams = it.toFloat() },
                                actionDescription = stringResource(R.string.showcase_type_weight),
                            ),
                    )
                }
                Section(R.string.showcase_section_chips) {
                    VytaChipRow {
                        VytaChip(stringResource(R.string.showcase_item_oats))
                        VytaDraftChip(
                            stringResource(R.string.showcase_item_draft),
                            spokenText = stringResource(R.string.showcase_item_draft_spoken),
                        )
                    }
                    VytaRadioChipRow {
                        listOf(R.string.showcase_unit_g, R.string.showcase_unit_cup, R.string.showcase_unit_pack)
                            .forEachIndexed { i, res ->
                                VytaRadioChip(stringResource(res), selected = unit == i, onClick = { unit = i })
                            }
                    }
                }
                Section(R.string.showcase_section_progress) {
                    VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 420, draftKcal = 490))
                    VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 2380, draftKcal = 490))
                    VytaDayProgress(DayProgress.of(goalKcal = 0, eatenKcal = 320, draftKcal = 0), isToday = false)
                    VytaDayProgress(
                        DayProgress.of(goalKcal = 2150, eatenKcal = 420, draftKcal = 0),
                        pending =
                            listOf(
                                VytaPendingMeal(
                                    footer = stringResource(R.string.showcase_pending_footer),
                                    spoken = stringResource(R.string.showcase_pending_spoken),
                                ),
                            ),
                    )
                    VytaDayProgress(
                        DayProgress.of(goalKcal = 2150, eatenKcal = 0, draftKcal = 0),
                        caption = stringResource(R.string.showcase_day_started),
                    )
                    VytaMacroRow(
                        listOf(
                            macro(R.string.showcase_protein, 15, 141, 0.11f),
                            macro(R.string.showcase_fat, 11, 63, 0.16f),
                            macro(R.string.showcase_carbs, 1284, 2550, 0.5f),
                        ),
                    )
                }
                Section(R.string.showcase_section_meals) {
                    VytaMealCard(
                        title = stringResource(R.string.showcase_breakfast),
                        time = stringResource(R.string.showcase_breakfast_time),
                        kcal = BREAKFAST_KCAL,
                        kcalUnit = stringResource(R.string.showcase_kcal),
                        lines = listOf(VytaMealLine(stringResource(R.string.showcase_item_oats), "250 г")),
                        description = "${stringResource(R.string.showcase_breakfast)}, ${spokenKcal(BREAKFAST_KCAL)}",
                        clickLabel = stringResource(R.string.showcase_edit),
                        onClick = {},
                        addDescription = stringResource(R.string.showcase_edit),
                        onAdd = {},
                    )
                    VytaDraftMealCard(
                        title = stringResource(R.string.showcase_lunch),
                        time = stringResource(R.string.showcase_lunch_time),
                        state =
                            VytaDraftState.Processing(
                                status = stringResource(R.string.showcase_processing),
                                cancelLabel = stringResource(R.string.showcase_cancel),
                                cancelDescription = stringResource(R.string.showcase_cancel_description),
                                hint = stringResource(R.string.showcase_processing_hint),
                                onCancel = {},
                            ),
                    )
                    VytaDraftMealCard(
                        title = stringResource(R.string.showcase_lunch),
                        time = stringResource(R.string.showcase_lunch_time),
                        state =
                            VytaDraftState.Ready(
                                summary = stringResource(R.string.showcase_draft_summary),
                                summarySpoken = stringResource(R.string.showcase_draft_summary_spoken),
                                actionLabel = stringResource(R.string.showcase_review),
                                items =
                                    listOf(
                                        VytaDraftItem(
                                            stringResource(R.string.showcase_item_draft),
                                            stringResource(R.string.showcase_item_draft_spoken),
                                        ),
                                    ),
                                onReview = {},
                            ),
                    )
                    VytaEmptyMealCard(
                        title = stringResource(R.string.showcase_snack),
                        hint = stringResource(R.string.showcase_empty),
                        actionLabel = stringResource(R.string.showcase_add),
                        actionDescription = stringResource(R.string.showcase_add_snack),
                        onAdd = {},
                    )
                    VytaEmptyMealCard(
                        title = stringResource(R.string.showcase_dinner_title),
                        hint = stringResource(R.string.showcase_dinner_hint),
                        actionLabel = stringResource(R.string.showcase_add),
                        actionDescription = stringResource(R.string.showcase_add_dinner),
                        onAdd = {},
                        repeat =
                            VytaRepeatAction(
                                stringResource(R.string.showcase_repeat),
                                stringResource(R.string.showcase_repeat_description),
                                {},
                            ),
                    )
                }
                Section(R.string.showcase_section_forms) {
                    var email by rememberSaveable { mutableStateOf("") }
                    var shown by rememberSaveable { mutableStateOf(false) }
                    VytaTextField(
                        value = email.ifEmpty { stringResource(R.string.showcase_email_value) },
                        onValueChange = { email = it },
                        label = stringResource(R.string.showcase_email_label),
                    )
                    VytaTextField(
                        value = "",
                        onValueChange = {},
                        label = stringResource(R.string.showcase_password_label),
                        placeholder = stringResource(R.string.showcase_password_hint),
                        passwordToggle =
                            VytaPasswordToggle(
                                shown,
                                stringResource(R.string.showcase_password_show),
                                stringResource(R.string.showcase_password_hide),
                                onToggle = { shown = !shown },
                            ),
                    )
                    VytaTextField(
                        value = "short",
                        onValueChange = {},
                        label = stringResource(R.string.showcase_password_label),
                        errorText = stringResource(R.string.showcase_password_error),
                    )
                    VytaTopBar(onBack = {}, title = stringResource(R.string.showcase_topbar_title))
                    VytaTopBar(
                        onBack = {},
                        progress = VytaStepProgress(2, 4, stringResource(R.string.showcase_step_spoken)),
                    )
                    VytaBanner(text = stringResource(R.string.sync_banner_offline))
                    VytaBanner(
                        text = pluralStringResource(R.plurals.diary_banner_failed, 3, 3),
                        action = VytaBannerAction(stringResource(R.string.sync_retry)) {},
                        tone = VytaBannerTone.Error,
                    )
                    VytaDock(onScan = {}, onSearch = {})
                }
                Section(R.string.showcase_section_overlays) {
                    VytaSheetHandle()
                    VytaSheetBody(
                        title = stringResource(R.string.showcase_sheet_title),
                        message = stringResource(R.string.showcase_sheet_message),
                        icon = R.drawable.ic_ph_clock,
                    ) {
                        VytaSecondaryButton(stringResource(R.string.showcase_ok), {}, Modifier.fillMaxWidth())
                    }
                    VytaConfirmDialogContent(
                        title = stringResource(R.string.showcase_confirm_title),
                        message = stringResource(R.string.showcase_confirm_message),
                        primary = null,
                        destructive = VytaDialogAction(stringResource(R.string.showcase_confirm_delete)) {},
                        cancel = VytaDialogAction(stringResource(R.string.showcase_cancel)) {},
                    )
                    VytaConfirmDialogContent(
                        title = stringResource(R.string.showcase_confirm_title),
                        message = stringResource(R.string.showcase_confirm_message),
                        primary = null,
                        destructive = VytaDialogAction(stringResource(R.string.showcase_confirm_delete)) {},
                        cancel = VytaDialogAction(stringResource(R.string.showcase_cancel)) {},
                        sending = VytaDialogSending(stringResource(R.string.showcase_sending)),
                    )
                }
                Section(R.string.showcase_section_numbers) {
                    VytaHeroNumber(
                        value = NumberFormat.integer(1730),
                        unit = stringResource(R.string.showcase_kcal_of_goal),
                    )
                    VytaHeroNumber(
                        value = NumberFormat.integer(11_111),
                        unit = stringResource(R.string.showcase_kcal_of_goal),
                    )
                    VytaNumberText(420, unit = stringResource(R.string.showcase_kcal))
                }
                Section(R.string.showcase_section_hatch) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(SwatchHeight)
                                .vytaHatch(colors.hatch, colors.track, VytaShapes.Chip),
                    ) {}
                }
                Text(
                    text = stringResource(R.string.showcase_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun macro(
    @StringRes label: Int,
    consumed: Int,
    plan: Int,
    fraction: Float,
): VytaMacro {
    val name = stringResource(label)
    return VytaMacro(
        label = name,
        valueText = NumberFormat.integer(consumed),
        ofText = stringResource(R.string.showcase_macro_of, NumberFormat.integer(plan)),
        fraction = fraction,
        description = macroDescription(name, consumed, plan),
    )
}

@Composable
private fun Section(
    @StringRes titleRes: Int,
    content: @Composable () -> Unit,
) {
    val colors = VytaTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall, color = colors.accentText)
        content()
    }
}
