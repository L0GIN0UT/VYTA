@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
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
import app.vyta.shared.presentation.food.FormError
import app.vyta.shared.presentation.food.KcalMismatchPrompt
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
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec

private const val STACK_FONT_SCALE = 1.3f
private const val SIDE_BY_SIDE_MIN_WIDTH_DP = 400
private const val GTIN_WIDTH_WEIGHT = 1.3f
private const val NAME_MAX_LINES = 3
private const val QUARTER_TURN = 90f
private val CaretSize = 20.dp
private val ChipRemoveIcon = 20.dp
private val MessageIcon = 24.dp
private val WarnBorder = 1.5.dp

/** Manual food form: name, per-100 g values, optional details and household units. Stateless. */
@Composable
fun ManualFoodScreen(
    state: ManualFoodUiState,
    onEvent: (ManualFoodEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val requesters = remember { ManualFoodField.entries.associateWith { FocusRequester() } }
    // A rejected save moves focus to the first wrong field, every time (the counter changes even for equal errors).
    LaunchedEffect(state.failedSaves) {
        if (state.failedSaves > 0) {
            ManualFoodField.entries.firstOrNull { it in state.errors }?.let { field ->
                // A requester whose field is not on screen (a closed editor) must not crash the screen.
                try {
                    requesters.getValue(field).requestFocus()
                } catch (_: IllegalStateException) {
                    // FocusRequester throws ISE when its node is not attached; focus simply stays where it is.
                }
            }
        }
    }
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
        VytaTopBar(
            onBack = onBack,
            title = stringResource(if (state.review) R.string.manual_review_title else R.string.manual_title),
        )
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = VytaSpacing.L),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
        ) {
            Text(
                stringResource(R.string.manual_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.sec,
            )
            if (state.review) ReviewNote()
            IdentityFields(state, onEvent, requesters)
            NutrientFields(state, onEvent, requesters)
            state.mismatch?.let { MismatchPrompt(it, onEvent) }
            state.formError?.let { FormErrorBanner(it) }
            DetailsSection(state, onEvent, requesters)
            UnitsSection(state, onEvent, requesters)
            if (!state.review) ShareSwitch(state.shareRequested, { onEvent(ManualFoodEvent.ShareChanged(it)) })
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
    requester: FocusRequester,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    maxLines: Int = 1,
) {
    val resources = LocalResources.current
    VytaTextField(
        value = value,
        onValueChange = { onEvent(ManualFoodEvent.FieldChanged(field, it)) },
        label = label,
        modifier = modifier.focusRequester(requester).testTag(FoodTags.field(field)),
        placeholder = placeholder,
        errorText = state.errors[field]?.let { resources.fieldErrorText(field, it, value) },
        maxLines = maxLines,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = keyboard,
                capitalization =
                    if (keyboard ==
                        KeyboardType.Text
                    ) {
                        KeyboardCapitalization.Sentences
                    } else {
                        KeyboardCapitalization.None
                    },
                imeAction = ImeAction.Next,
            ),
    )
}

@Composable
private fun IdentityFields(
    state: ManualFoodUiState,
    onEvent: (ManualFoodEvent) -> Unit,
    requesters: Map<ManualFoodField, FocusRequester>,
) {
    // Brand and barcode share a line only on a wide screen at a normal font: the 13 digits are never cut.
    val stacked =
        LocalConfiguration.current.screenWidthDp < SIDE_BY_SIDE_MIN_WIDTH_DP ||
            LocalDensity.current.fontScale >= STACK_FONT_SCALE
    ManualField(
        state,
        ManualFoodField.NAME,
        state.form.name,
        stringResource(R.string.manual_name),
        onEvent,
        requesters.getValue(ManualFoodField.NAME),
        placeholder = stringResource(R.string.manual_name_placeholder),
        maxLines = NAME_MAX_LINES,
    )
    val brand: @Composable (Modifier) -> Unit = {
        ManualField(
            state,
            ManualFoodField.BRAND,
            state.form.brand,
            stringResource(R.string.manual_brand),
            onEvent,
            requesters.getValue(ManualFoodField.BRAND),
            modifier = it,
        )
    }
    val gtin: @Composable (Modifier) -> Unit = {
        ManualField(
            state,
            ManualFoodField.GTIN,
            state.form.gtin,
            stringResource(R.string.manual_gtin),
            onEvent,
            requesters.getValue(ManualFoodField.GTIN),
            modifier = it,
            placeholder = stringResource(R.string.manual_gtin_placeholder),
            keyboard = KeyboardType.Number,
        )
    }
    if (stacked) {
        brand(Modifier)
        gtin(Modifier)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            // The 13 digits of a barcode need more room than a brand does: they are never cut.
            brand(Modifier.weight(1f))
            gtin(Modifier.weight(GTIN_WIDTH_WEIGHT))
        }
    }
}

@Composable
private fun NumberRow(
    state: ManualFoodUiState,
    field: ManualFoodField,
    value: String,
    rows: Triple<Int, Int, Int>,
    onEvent: (ManualFoodEvent) -> Unit,
    requester: FocusRequester,
    ime: ImeAction,
    note: String? = null,
) {
    val resources = LocalResources.current
    NutrientRow(
        label = stringResource(rows.first),
        unit = stringResource(rows.third),
        spokenLabel = stringResource(rows.second),
        value = value,
        onValueChange = { onEvent(ManualFoodEvent.FieldChanged(field, it)) },
        focusRequester = requester,
        imeAction = ime,
        modifier = Modifier.testTag(FoodTags.field(field)),
        errorText = state.errors[field]?.let { resources.fieldErrorText(field, it, value) },
        note = note,
    )
}

@Composable
private fun NutrientFields(
    state: ManualFoodUiState,
    onEvent: (ManualFoodEvent) -> Unit,
    requesters: Map<ManualFoodField, FocusRequester>,
) {
    val colors = VytaTheme.colors
    val lastIme = if (state.detailsExpanded) ImeAction.Next else ImeAction.Done
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf2)
                .padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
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
        val unitG = R.string.manual_unit_g
        NumberRow(
            state,
            ManualFoodField.KCAL,
            state.form.kcal,
            Triple(R.string.manual_row_kcal, R.string.manual_kcal, R.string.manual_unit_kcal),
            onEvent,
            requesters.getValue(ManualFoodField.KCAL),
            ImeAction.Next,
            note =
                stringResource(R.string.manual_kcal_note).takeIf { state.mismatch != null }
                    ?: missingValueNote(state.review, state.form.kcal),
        )
        NumberRow(
            state,
            ManualFoodField.PROTEIN,
            state.form.protein,
            Triple(R.string.manual_row_protein, R.string.manual_protein, unitG),
            onEvent,
            requesters.getValue(ManualFoodField.PROTEIN),
            ImeAction.Next,
            note = missingValueNote(state.review, state.form.protein),
        )
        NumberRow(
            state,
            ManualFoodField.FAT,
            state.form.fat,
            Triple(R.string.manual_row_fat, R.string.manual_fat, unitG),
            onEvent,
            requesters.getValue(ManualFoodField.FAT),
            ImeAction.Next,
            note = missingValueNote(state.review, state.form.fat),
        )
        NumberRow(
            state,
            ManualFoodField.CARBS,
            state.form.carbs,
            Triple(R.string.manual_row_carbs, R.string.manual_carbs, unitG),
            onEvent,
            requesters.getValue(ManualFoodField.CARBS),
            lastIme,
            note = missingValueNote(state.review, state.form.carbs),
        )
    }
}

@Composable
private fun MismatchPrompt(prompt: KcalMismatchPrompt, onEvent: (ManualFoodEvent) -> Unit) {
    val colors = VytaTheme.colors
    val enteredText = formatQuantity(prompt.entered)
    val suggestedText = formatQuantity(prompt.suggested.toDouble())
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.surf, VytaShapes.Card)
                .border(WarnBorder, colors.hatch, VytaShapes.Card)
                .padding(VytaSpacing.L)
                .semantics { liveRegion = LiveRegionMode.Assertive },
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Icon(painterResource(R.drawable.ic_ph_info), null, Modifier.size(MessageIcon), colors.sec)
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
                Text(
                    stringResource(R.string.manual_mismatch_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                )
                val body =
                    if (prompt.canFix) {
                        stringResource(R.string.manual_mismatch_body, suggestedText, enteredText)
                    } else {
                        stringResource(R.string.manual_mismatch_body_more, suggestedText, enteredText)
                    }
                Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.sec)
            }
        }
        if (prompt.canFix) {
            VytaSecondaryButton(
                text = stringResource(R.string.manual_mismatch_fix, suggestedText),
                onClick = { onEvent(ManualFoodEvent.FixKcal) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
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
private fun DetailsSection(
    state: ManualFoodUiState,
    onEvent: (ManualFoodEvent) -> Unit,
    requesters: Map<ManualFoodField, FocusRequester>,
) {
    val colors = VytaTheme.colors
    val expandedState = stringResource(if (state.detailsExpanded) R.string.state_expanded else R.string.state_collapsed)
    val reduceMotion = LocalReduceMotion.current
    val caretTurn by animateFloatAsState(if (state.detailsExpanded) QUARTER_TURN else 0f, vytaSpec(), label = "caret")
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
                modifier = Modifier.size(CaretSize).graphicsLayer { rotationZ = caretTurn },
            )
        }
        AnimatedVisibility(
            visible = state.detailsExpanded,
            enter = if (reduceMotion) EnterTransition.None else expandVertically(spring()) + fadeIn(spring()),
            exit = if (reduceMotion) ExitTransition.None else shrinkVertically(spring()) + fadeOut(spring()),
        ) {
            val unitG = R.string.manual_unit_g
            Column(
                modifier = Modifier.padding(start = VytaSpacing.L, end = VytaSpacing.L, bottom = VytaSpacing.L),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                NumberRow(
                    state,
                    ManualFoodField.FIBER,
                    state.form.fiber,
                    Triple(R.string.product_fiber, R.string.manual_fiber, unitG),
                    onEvent,
                    requesters.getValue(ManualFoodField.FIBER),
                    ImeAction.Next,
                )
                NumberRow(
                    state,
                    ManualFoodField.SUGAR,
                    state.form.sugar,
                    Triple(R.string.product_sugar, R.string.manual_sugar, unitG),
                    onEvent,
                    requesters.getValue(ManualFoodField.SUGAR),
                    ImeAction.Next,
                )
                NumberRow(
                    state,
                    ManualFoodField.SALT,
                    state.form.salt,
                    Triple(R.string.product_salt, R.string.manual_salt, unitG),
                    onEvent,
                    requesters.getValue(ManualFoodField.SALT),
                    ImeAction.Done,
                )
            }
        }
    }
}

@Composable
private fun UnitsSection(
    state: ManualFoodUiState,
    onEvent: (ManualFoodEvent) -> Unit,
    requesters: Map<ManualFoodField, FocusRequester>,
) {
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
            UnitEditorForm(state, editor.name, editor.grams, onEvent, requesters)
        } else if (state.canAddUnit) {
            VytaOutlineButton(
                text = stringResource(R.string.manual_unit_add),
                onClick = { onEvent(ManualFoodEvent.OpenUnitEditor) },
                leadingIcon = R.drawable.ic_ph_plus,
            )
        }
    }
}

/** The chip only shows the measure; the cross is the one 48 dp control that removes it. */
@Composable
private fun UnitChip(unit: ManualUnit, onRemove: () -> Unit) {
    val colors = VytaTheme.colors
    val removeLabel = stringResource(R.string.manual_unit_remove, unit.name)
    Row(
        modifier = Modifier.clip(VytaShapes.Control).background(colors.surf2).padding(start = VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.manual_unit_chip, unit.name, formatQuantity(unit.grams)),
            style = MaterialTheme.typography.labelMedium,
            color = colors.ink,
        )
        Box(
            modifier =
                Modifier
                    .size(VytaSpacing.MinTouchTarget)
                    .clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = removeLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_ph_x), null, Modifier.size(ChipRemoveIcon), colors.sec)
        }
    }
}

@Composable
private fun UnitEditorForm(
    state: ManualFoodUiState,
    name: String,
    grams: String,
    onEvent: (ManualFoodEvent) -> Unit,
    requesters: Map<ManualFoodField, FocusRequester>,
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
            modifier =
                Modifier
                    .focusRequester(
                        requesters.getValue(ManualFoodField.UNIT_NAME),
                    ).testTag(FoodTags.field(ManualFoodField.UNIT_NAME)),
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
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            modifier =
                Modifier
                    .focusRequester(
                        requesters.getValue(ManualFoodField.UNIT_GRAMS),
                    ).testTag(FoodTags.field(ManualFoodField.UNIT_GRAMS)),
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
            VytaPrimaryButton(
                text = stringResource(if (state.saving) R.string.manual_saving else R.string.manual_save),
                onClick = { onEvent(ManualFoodEvent.Save) },
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth().testTag(FoodTags.MANUAL_SAVE),
            )
        }
    }
}
