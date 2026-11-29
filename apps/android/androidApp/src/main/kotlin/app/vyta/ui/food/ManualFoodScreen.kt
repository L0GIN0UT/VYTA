@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.FormError
import app.vyta.shared.presentation.food.ManualFoodEvent
import app.vyta.shared.presentation.food.ManualFoodField
import app.vyta.shared.presentation.food.ManualFoodUiState
import app.vyta.shared.presentation.food.ManualUnit
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaChipRow
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val STACK_FONT_SCALE = 1.5f
private const val NAME_MAX_LINES = 3
private const val QUARTER_TURN = 90f
private val CaretSize = 20.dp
private val ChipRemoveSize = 20.dp

/** Manual food form: name, per-100 g values, optional details and household units. Stateless. */
@Composable
fun ManualFoodScreen(
    state: ManualFoodUiState,
    onEvent: (ManualFoodEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).imePadding()
                .testTag(FoodTags.MANUAL_SCREEN),
    ) {
        VytaTopBar(onBack = onBack, title = stringResource(R.string.manual_title))
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = VytaSpacing.L),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
        ) {
            Text(
                stringResource(R.string.manual_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.sec,
            )
            IdentityFields(state, onEvent)
            NutrientFields(state, onEvent)
            state.mismatch?.let { MismatchPrompt(it.suggested, it.entered, onEvent) }
            state.formError?.let { FormErrorBanner(it) }
            DetailsSection(state, onEvent)
            UnitsSection(state, onEvent)
        }
        SaveBar(state, onEvent)
    }
}

@Composable
private fun ManualField(
    state: ManualFoodUiState,
    field: ManualFoodField,
    value: String,
    label: String,
    onEvent: (ManualFoodEvent) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    numeric: Boolean = true,
    maxLines: Int = 1,
    ime: ImeAction = ImeAction.Next,
) {
    val resources = LocalResources.current
    VytaTextField(
        value = value,
        onValueChange = { onEvent(ManualFoodEvent.FieldChanged(field, it)) },
        label = label,
        modifier = modifier.testTag(FoodTags.field(field)),
        placeholder = placeholder,
        errorText = state.errors[field]?.let { resources.fieldErrorText(field, it) },
        supportingText = supportingText,
        maxLines = maxLines,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text,
                capitalization = if (numeric) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
                imeAction = ime,
            ),
    )
}

@Composable
private fun IdentityFields(state: ManualFoodUiState, onEvent: (ManualFoodEvent) -> Unit) {
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    ManualField(
        state,
        ManualFoodField.NAME,
        state.form.name,
        stringResource(R.string.manual_name),
        onEvent,
        placeholder = stringResource(R.string.manual_name_placeholder),
        numeric = false,
        maxLines = NAME_MAX_LINES,
    )
    val brand: @Composable (Modifier) -> Unit = {
        ManualField(
            state,
            ManualFoodField.BRAND,
            state.form.brand,
            stringResource(R.string.manual_brand),
            onEvent,
            modifier = it,
            numeric = false,
        )
    }
    val gtin: @Composable (Modifier) -> Unit = {
        ManualField(
            state,
            ManualFoodField.GTIN,
            state.form.gtin,
            stringResource(R.string.manual_gtin),
            onEvent,
            modifier = it,
            placeholder = stringResource(R.string.manual_gtin_placeholder),
        )
    }
    if (stacked) {
        brand(Modifier)
        gtin(Modifier)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            brand(Modifier.weight(1f))
            gtin(Modifier.weight(1f))
        }
    }
}

@Composable
private fun NutrientFields(state: ManualFoodUiState, onEvent: (ManualFoodEvent) -> Unit) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Column {
            Text(
                stringResource(R.string.manual_per100_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.manual_per100_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
        ManualField(
            state,
            ManualFoodField.KCAL,
            state.form.kcal,
            stringResource(R.string.manual_kcal),
            onEvent,
            supportingText = stringResource(R.string.manual_kcal_note).takeIf { state.mismatch != null },
        )
        ManualField(
            state,
            ManualFoodField.PROTEIN,
            state.form.protein,
            stringResource(R.string.manual_protein),
            onEvent,
        )
        ManualField(state, ManualFoodField.FAT, state.form.fat, stringResource(R.string.manual_fat), onEvent)
        ManualField(state, ManualFoodField.CARBS, state.form.carbs, stringResource(R.string.manual_carbs), onEvent)
    }
}

@Composable
private fun MismatchPrompt(
    suggested: Int,
    entered: Double,
    onEvent: (ManualFoodEvent) -> Unit,
) {
    val colors = VytaTheme.colors
    val enteredText = NumberFormat.integer(entered.toInt())
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .border(1.5.dp, colors.hatch, VytaShapes.Card)
                .background(colors.surf, VytaShapes.Card)
                .padding(VytaSpacing.L)
                .semantics { liveRegion = LiveRegionMode.Assertive },
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Icon(painterResource(R.drawable.ic_ph_info), null, Modifier.size(VytaSpacing.Xxl), colors.ink)
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
                Text(
                    stringResource(R.string.manual_mismatch_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                )
                Text(
                    stringResource(R.string.manual_mismatch_body, NumberFormat.integer(suggested), enteredText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.sec,
                )
            }
        }
        VytaSecondaryButton(
            text = stringResource(R.string.manual_mismatch_fix, NumberFormat.integer(suggested)),
            onClick = { onEvent(ManualFoodEvent.FixKcal) },
            modifier = Modifier.fillMaxWidth(),
        )
        VytaOutlineButton(
            text = stringResource(R.string.manual_mismatch_keep, enteredText),
            onClick = { onEvent(ManualFoodEvent.KeepKcal) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FormErrorBanner(error: FormError) {
    VytaBanner(
        text =
            stringResource(
                if (error ==
                    FormError.MACROS_EXCEED_WEIGHT
                ) {
                    R.string.manual_form_macros
                } else {
                    R.string.manual_form_failed
                },
            ),
        tone = VytaBannerTone.Error,
        icon = R.drawable.ic_ph_warning_circle,
    )
}

@Composable
private fun DetailsSection(state: ManualFoodUiState, onEvent: (ManualFoodEvent) -> Unit) {
    val colors = VytaTheme.colors
    val expandedState = stringResource(if (state.detailsExpanded) R.string.state_expanded else R.string.state_collapsed)
    Column(Modifier.fillMaxWidth().clip(VytaShapes.Card).background(colors.surf)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VytaSpacing.ButtonLarge)
                    .clickable(role = Role.Button) { onEvent(ManualFoodEvent.ToggleDetails) }
                    .semantics { stateDescription = expandedState }
                    .padding(horizontal = VytaSpacing.L),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.manual_details),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink,
                )
                Text(
                    stringResource(R.string.manual_details_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_right),
                contentDescription = null,
                tint = colors.sec,
                modifier =
                    Modifier.size(CaretSize).graphicsLayer {
                        rotationZ =
                            if (state.detailsExpanded) QUARTER_TURN else 0f
                    },
            )
        }
        if (state.detailsExpanded) {
            Column(
                modifier = Modifier.padding(start = VytaSpacing.L, end = VytaSpacing.L, bottom = VytaSpacing.L),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            ) {
                ManualField(
                    state,
                    ManualFoodField.FIBER,
                    state.form.fiber,
                    stringResource(R.string.manual_fiber),
                    onEvent,
                )
                ManualField(
                    state,
                    ManualFoodField.SUGAR,
                    state.form.sugar,
                    stringResource(R.string.manual_sugar),
                    onEvent,
                )
                ManualField(state, ManualFoodField.SALT, state.form.salt, stringResource(R.string.manual_salt), onEvent)
            }
        }
    }
}

@Composable
private fun UnitsSection(state: ManualFoodUiState, onEvent: (ManualFoodEvent) -> Unit) {
    val colors = VytaTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S), verticalAlignment = Alignment.Bottom) {
            Text(
                stringResource(R.string.manual_units_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.manual_units_optional),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
        if (state.units.isNotEmpty()) {
            VytaChipRow {
                state.units.forEachIndexed {
                    index,
                    unit,
                    ->
                    UnitChip(unit) { onEvent(ManualFoodEvent.RemoveUnit(index)) }
                }
            }
        }
        val editor = state.unitEditor
        if (editor != null) {
            UnitEditorForm(state, editor.name, editor.grams, onEvent)
        } else if (state.canAddUnit) {
            VytaOutlineButton(
                text = stringResource(R.string.manual_unit_add),
                onClick = { onEvent(ManualFoodEvent.OpenUnitEditor) },
                leadingIcon = R.drawable.ic_ph_plus,
            )
        }
    }
}

@Composable
private fun UnitChip(unit: ManualUnit, onRemove: () -> Unit) {
    val colors = VytaTheme.colors
    val removeLabel = stringResource(R.string.manual_unit_remove, unit.name)
    Row(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .background(colors.surf)
                .clickable(role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = removeLabel }
                .padding(start = VytaSpacing.M, end = VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Text(
            stringResource(R.string.manual_unit_chip, unit.name, formatQuantity(unit.grams)),
            style = MaterialTheme.typography.labelMedium,
            color = colors.ink,
        )
        Icon(painterResource(R.drawable.ic_ph_x), null, Modifier.size(ChipRemoveSize), colors.sec)
    }
}

@Composable
private fun UnitEditorForm(
    state: ManualFoodUiState,
    name: String,
    grams: String,
    onEvent: (ManualFoodEvent) -> Unit,
) {
    val resources = LocalResources.current
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
        VytaTextField(
            value = name,
            onValueChange = { onEvent(ManualFoodEvent.UnitNameChanged(it)) },
            label = stringResource(R.string.manual_unit_name),
            placeholder = stringResource(R.string.manual_unit_name_placeholder),
            errorText =
                state.errors[ManualFoodField.UNIT_NAME]?.let {
                    resources.fieldErrorText(
                        ManualFoodField.UNIT_NAME,
                        it,
                    )
                },
            modifier = Modifier.testTag(FoodTags.field(ManualFoodField.UNIT_NAME)),
        )
        VytaTextField(
            value = grams,
            onValueChange = { onEvent(ManualFoodEvent.UnitGramsChanged(it)) },
            label = stringResource(R.string.manual_unit_grams),
            errorText =
                state.errors[ManualFoodField.UNIT_GRAMS]?.let {
                    resources.fieldErrorText(
                        ManualFoodField.UNIT_GRAMS,
                        it,
                    )
                },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.testTag(FoodTags.field(ManualFoodField.UNIT_GRAMS)),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            VytaSecondaryButton(
                text = stringResource(R.string.manual_unit_confirm),
                onClick = { onEvent(ManualFoodEvent.ConfirmUnit) },
                modifier = Modifier.weight(1f),
            )
            VytaTextButton(
                text = stringResource(R.string.manual_unit_cancel),
                onClick = { onEvent(ManualFoodEvent.CloseUnitEditor) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SaveBar(state: ManualFoodUiState, onEvent: (ManualFoodEvent) -> Unit) {
    val colors = VytaTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.bg).reportsBottomObstruction()) {
        HorizontalDivider(color = colors.dockLine)
        Column(
            modifier = Modifier.padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            Text(
                stringResource(R.string.manual_footnote),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
            VytaPrimaryButton(
                text = stringResource(if (state.saving) R.string.manual_saving else R.string.manual_save),
                onClick = { onEvent(ManualFoodEvent.Save) },
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth().testTag(FoodTags.MANUAL_SAVE),
            )
        }
    }
}
