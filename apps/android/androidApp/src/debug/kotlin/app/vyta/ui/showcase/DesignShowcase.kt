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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.components.VytaButtonSize
import app.vyta.ui.components.VytaChip
import app.vyta.ui.components.VytaChipRow
import app.vyta.ui.components.VytaDayProgress
import app.vyta.ui.components.VytaDraftChip
import app.vyta.ui.components.VytaDraftMealCard
import app.vyta.ui.components.VytaEmptyMealCard
import app.vyta.ui.components.VytaMealCard
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.vytaHatch
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val FontScales = listOf(1f, 1.3f, 2f)
private const val WEIGHT_STEP = 0.1f
private const val START_WEIGHT = 78.4f
private val SwatchHeight = 24.dp

/** Debug-only gallery of every design-system token and component, with theme and font-scale switches. */
@Composable
fun DesignShowcase() {
    var dark by rememberSaveable { mutableStateOf(false) }
    var scaleIndex by rememberSaveable { mutableIntStateOf(0) }
    var unit by rememberSaveable { mutableIntStateOf(0) }
    var weight by rememberSaveable { mutableStateOf(START_WEIGHT) }
    val base = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(base.density, FontScales[scaleIndex]),
    ) {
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
                    VytaChipRow {
                        VytaRadioChip(stringResource(R.string.showcase_light), selected = !dark, onClick = {
                            dark =
                                false
                        })
                        VytaRadioChip(
                            stringResource(R.string.showcase_dark),
                            selected = dark,
                            onClick = { dark = true },
                        )
                        FontScales.forEachIndexed { i, s ->
                            VytaRadioChip("${(s * 100).toInt()}%", selected = scaleIndex == i, onClick = {
                                scaleIndex =
                                    i
                            })
                        }
                    }
                }
                Section(R.string.showcase_section_buttons) {
                    VytaPrimaryButton(
                        stringResource(R.string.showcase_action),
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    VytaPrimaryButton(
                        text = stringResource(R.string.showcase_action),
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                        enabled = false,
                    )
                    VytaSecondaryButton(
                        text = stringResource(R.string.showcase_photo),
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = R.drawable.ic_ph_camera,
                    )
                    VytaOutlineButton(
                        text = stringResource(R.string.showcase_search),
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                        size = VytaButtonSize.Medium,
                        leadingIcon = R.drawable.ic_ph_magnifying_glass,
                    )
                }
                Section(R.string.showcase_section_stepper) {
                    VytaStepper(
                        label = stringResource(R.string.showcase_weight_label),
                        valueText = NumberFormat.decimal(weight.toDouble(), 1),
                        unit = stringResource(R.string.showcase_kg),
                        decrementDescription = stringResource(R.string.showcase_less),
                        incrementDescription = stringResource(R.string.showcase_more),
                        onDecrement = { weight -= WEIGHT_STEP },
                        onIncrement = { weight += WEIGHT_STEP },
                        rangeInfo = ProgressBarRangeInfo(weight, 20f..300f),
                    )
                    VytaStepper(
                        label = stringResource(R.string.showcase_weight_label),
                        valueText = "250",
                        unit = "г",
                        decrementDescription = stringResource(R.string.showcase_less),
                        incrementDescription = stringResource(R.string.showcase_more),
                        onDecrement = {},
                        onIncrement = {},
                        rangeInfo = ProgressBarRangeInfo(250f, 0f..1000f),
                        size = VytaStepperSize.Compact,
                    )
                }
                Section(R.string.showcase_section_chips) {
                    VytaChipRow {
                        VytaChip(stringResource(R.string.showcase_item_oats))
                        VytaDraftChip(stringResource(R.string.showcase_item_draft))
                    }
                    VytaChipRow {
                        listOf(R.string.showcase_unit_g, R.string.showcase_unit_cup, R.string.showcase_unit_pack)
                            .forEachIndexed { i, res ->
                                VytaRadioChip(stringResource(res), selected = unit == i, onClick = { unit = i })
                            }
                    }
                }
                Section(R.string.showcase_section_progress) {
                    VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 420, draftKcal = 490))
                    VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 2380, draftKcal = 0))
                }
                Section(R.string.showcase_section_meals) {
                    VytaMealCard(
                        title = stringResource(R.string.showcase_breakfast),
                        time = "8:40",
                        kcal = 420,
                        kcalUnit = stringResource(R.string.showcase_kcal),
                        items = listOf(stringResource(R.string.showcase_item_oats)),
                        description = stringResource(R.string.showcase_breakfast),
                        onClick = {},
                    )
                    VytaDraftMealCard(
                        title = stringResource(R.string.showcase_lunch),
                        time = "13:15",
                        summary = stringResource(R.string.showcase_draft_summary),
                        actionLabel = stringResource(R.string.showcase_review),
                        items = listOf(stringResource(R.string.showcase_item_draft)),
                        onClick = {},
                    )
                    VytaEmptyMealCard(
                        title = stringResource(R.string.showcase_dinner),
                        hint = stringResource(R.string.showcase_empty),
                        addDescription = stringResource(R.string.showcase_add),
                        onAdd = {},
                    )
                }
                Section(R.string.showcase_section_numbers) {
                    VytaNumberText(
                        1730,
                        unit = stringResource(R.string.showcase_kcal),
                        style = MaterialTheme.typography.displayLarge,
                    )
                    VytaNumberText(
                        11_111,
                        unit = stringResource(R.string.showcase_kcal),
                        style = MaterialTheme.typography.displayLarge,
                    )
                }
                Section(R.string.showcase_section_hatch) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(
                                    SwatchHeight,
                                ).vytaHatch(colors.hatch, colors.track, VytaShapes.Chip),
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
