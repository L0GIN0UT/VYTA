package app.vyta.shared.presentation.food

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.DomainResult
import app.vyta.shared.food.CardItem
import app.vyta.shared.food.Limits
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.NutrientPlausibility
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.food.UnitInput
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.settings.SettingsStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Navigation argument: the name typed into the search box that found nothing, or [foodId] of a food to edit (the form
 * is then filled from it; editing a food that is not the user's own makes a private copy, see SaveManualFood).
 */
data class ManualFoodArgs(
    val prefillName: String?,
    val foodId: String? = null,
    /** A draft from the scanner (a known code with incomplete data); fills more than the name. */
    val prefill: ManualFoodPrefill? = null,
    /** The draft is unconfirmed: the form asks to check it against the pack ("Проверьте данные"). */
    val review: Boolean = false,
)

/** Values to start the form with, as the user would type them; empty means unknown. */
data class ManualFoodPrefill(
    val name: String = "",
    val brand: String = "",
    val gtin: String = "",
    val kcal: String = "",
    val protein: String = "",
    val fat: String = "",
    val carbs: String = "",
    val fiber: String = "",
    val sugar: String = "",
    val salt: String = "",
)

enum class ManualFoodField {
    NAME,
    BRAND,
    GTIN,
    KCAL,
    PROTEIN,
    FAT,
    CARBS,
    FIBER,
    SUGAR,
    SALT,
    UNIT_NAME,
    UNIT_GRAMS,
    ;

    val isDetail: Boolean get() = this == FIBER || this == SUGAR || this == SALT
}

/** What is wrong with one field; the UI turns it into Russian text. */
enum class FieldError {
    REQUIRED,
    NOT_A_NUMBER,
    TOO_LONG,
    INVALID_TEXT,
    GTIN_LENGTH,
    GTIN_CHECKSUM,
    KCAL_TOO_HIGH,
    OVER_100_G,
    SUGAR_ABOVE_CARBS,
    UNIT_TOO_HEAVY,
    NOT_POSITIVE,
    DUPLICATE_UNIT,
}

/** Problems that belong to the form as a whole, not to one field. */
enum class FormError { MACROS_EXCEED_WEIGHT, SAVE_FAILED }

/** Everything the user typed, as typed (numbers are parsed on save). */
data class ManualFoodForm(
    val name: String = "",
    val brand: String = "",
    val gtin: String = "",
    val kcal: String = "",
    val protein: String = "",
    val fat: String = "",
    val carbs: String = "",
    val fiber: String = "",
    val sugar: String = "",
    val salt: String = "",
)

data class ManualUnit(
    val name: String,
    val grams: Double,
    /** Set for a measure that already exists, so editing keeps it instead of replacing it. */
    val id: String? = null,
)

data class UnitEditor(
    val name: String = "",
    val grams: String = "",
)

/**
 * The entered kcal does not fit the macros; [suggested] is what the macros add up to (at most 902, the physical
 * limit). [canFix] is false when the macros give *less* than the label says: alcohol and sugar substitutes carry
 * energy the macros do not show, so "correcting" the label to the macros would be wrong.
 */
data class KcalMismatchPrompt(
    val entered: Double,
    val suggested: Int,
    val canFix: Boolean = true,
)

data class ManualFoodUiState(
    val form: ManualFoodForm,
    val errors: Map<ManualFoodField, FieldError>,
    val formError: FormError?,
    val detailsExpanded: Boolean,
    val units: List<ManualUnit>,
    val unitEditor: UnitEditor?,
    val mismatch: KcalMismatchPrompt?,
    val saving: Boolean,
    /** Counts rejected saves, so the screen can move focus to the first wrong field every time, not only once. */
    val failedSaves: Int = 0,
    /** The "offer to the shared catalog" switch; off by default: a new food is private (ADR-0013). */
    val shareRequested: Boolean = false,
    /** The consent dialog before a food that is offered to everyone is saved. */
    val consentOpen: Boolean = false,
    /** A draft to check against the pack: the form says so and unknown values are left empty. */
    val review: Boolean = false,
) {
    val canAddUnit: Boolean get() = units.size < ManualFoodViewModel.MAX_UNITS
}

sealed interface ManualFoodEvent {
    data class FieldChanged(
        val field: ManualFoodField,
        val text: String,
    ) : ManualFoodEvent

    data object ToggleDetails : ManualFoodEvent

    data object OpenUnitEditor : ManualFoodEvent

    data object CloseUnitEditor : ManualFoodEvent

    data class UnitNameChanged(
        val text: String,
    ) : ManualFoodEvent

    data class UnitGramsChanged(
        val text: String,
    ) : ManualFoodEvent

    data object ConfirmUnit : ManualFoodEvent

    data class RemoveUnit(
        val index: Int,
    ) : ManualFoodEvent

    data object Save : ManualFoodEvent

    /** "Исправить на N": puts the computed kcal into the field; the user saves again. */
    data object FixKcal : ManualFoodEvent

    /** "Оставить N": saves with the entered kcal. */
    data object KeepKcal : ManualFoodEvent

    data class ShareChanged(
        val offer: Boolean,
    ) : ManualFoodEvent

    /** "Предложить" in the consent dialog: saves the food as offered. */
    data object ConfirmShareConsent : ManualFoodEvent

    data object DismissShareConsent : ManualFoodEvent
}

sealed interface ManualFoodEffect {
    /** The food is stored; the screen opens its card. */
    data class Saved(
        val foodId: String,
    ) : ManualFoodEffect
}

private data class Model(
    val errors: Map<ManualFoodField, FieldError> = emptyMap(),
    val formError: FormError? = null,
    /** Null follows the "always show details" setting; a tap or an error in the details fixes it. */
    val detailsOverride: Boolean? = null,
    val units: List<ManualUnit> = emptyList(),
    val mismatch: KcalMismatchPrompt? = null,
    val saving: Boolean = false,
    val failedSaves: Int = 0,
    val shareRequested: Boolean = false,
    val consentOpen: Boolean = false,
    val consentGiven: Boolean = false,
)

@Suppress("TooManyFunctions") // one small handler per user action
class ManualFoodViewModel(
    private val args: ManualFoodArgs,
    private val saveFood: SaveManualFood,
    settings: SettingsStore,
    private val loadItem: LoadCardItem? = null,
) : ViewModel() {
    private val formFlow = MutableStateFlow(initialForm(args))
    private val editorFlow = MutableStateFlow<UnitEditor?>(null)
    private val model = MutableStateFlow(Model())
    private val detailsSetting = settings.settings.map { it.alwaysShowDetailedNutrients }
    private val effectChannel = Channel<ManualFoodEffect>(Channel.BUFFERED)

    /** What the text fields show: straight from the source, so a keystroke is never rendered from a stale copy. */
    val form: StateFlow<ManualFoodForm> = formFlow.asStateFlow()

    /** The unit being added, with the same direct path for its two text fields. */
    val unitEditor: StateFlow<UnitEditor?> = editorFlow.asStateFlow()

    val effects: Flow<ManualFoodEffect> = effectChannel.receiveAsFlow()

    init {
        val foodId = args.foodId
        if (foodId != null && loadItem != null) viewModelScope.launch { fillFrom(loadItem, foodId) }
    }

    val state: StateFlow<ManualFoodUiState> =
        combine(model, formFlow, editorFlow, detailsSetting) { current, typed, editor, setting ->
            ManualFoodUiState(
                form = typed,
                errors = current.errors,
                formError = current.formError,
                detailsExpanded = current.detailsOverride ?: setting,
                units = current.units,
                unitEditor = editor,
                mismatch = current.mismatch,
                saving = current.saving,
                failedSaves = current.failedSaves,
                shareRequested = current.shareRequested,
                consentOpen = current.consentOpen,
                review = args.review,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            ManualFoodUiState(
                formFlow.value,
                emptyMap(),
                null,
                false,
                emptyList(),
                null,
                null,
                false,
                review = args.review,
            ),
        )

    fun onEvent(event: ManualFoodEvent) {
        when (event) {
            is ManualFoodEvent.FieldChanged -> {
                change(event.field, event.text)
            }

            ManualFoodEvent.ToggleDetails -> {
                toggleDetails()
            }

            ManualFoodEvent.OpenUnitEditor -> {
                openUnitEditor()
            }

            ManualFoodEvent.CloseUnitEditor -> {
                closeEditor()
            }

            is ManualFoodEvent.UnitNameChanged -> {
                editUnit(ManualFoodField.UNIT_NAME) {
                    it.copy(name = event.text.withoutLineBreaks())
                }
            }

            is ManualFoodEvent.UnitGramsChanged -> {
                editUnit(ManualFoodField.UNIT_GRAMS) { it.copy(grams = event.text) }
            }

            ManualFoodEvent.ConfirmUnit -> {
                confirmUnit()
            }

            is ManualFoodEvent.RemoveUnit -> {
                removeUnit(event.index)
            }

            ManualFoodEvent.Save -> {
                save(mismatchConfirmed = false)
            }

            ManualFoodEvent.FixKcal -> {
                fixKcal()
            }

            ManualFoodEvent.KeepKcal -> {
                save(mismatchConfirmed = true)
            }

            is ManualFoodEvent.ShareChanged,
            ManualFoodEvent.ConfirmShareConsent,
            ManualFoodEvent.DismissShareConsent,
            -> {
                onShareEvent(event)
            }
        }
    }

    /** Editing: the form shows the stored values; a food already offered does not ask for the consent again. */
    private suspend fun fillFrom(load: LoadCardItem, foodId: String) {
        val item = (load(foodId) as? DomainResult.Success)?.value as? CardItem.OfFood ?: return
        val food = item.food
        val per100 = food.per100
        formFlow.value =
            ManualFoodForm(
                name = food.name,
                brand = food.brand.orEmpty(),
                gtin = food.gtin.orEmpty(),
                kcal = per100.kcal.asField(),
                protein = per100.protein.asField(),
                fat = per100.fat.asField(),
                carbs = per100.carbs.asField(),
                fiber = per100.fiber.asField(),
                sugar = per100.sugar.asField(),
                salt = per100.salt.asField(),
            )
        model.update {
            it.copy(
                units = item.units.map { unit -> ManualUnit(unit.name, unit.grams, unit.id) },
                shareRequested = food.shareRequested,
                consentGiven = food.shareRequested,
            )
        }
    }

    private fun onShareEvent(event: ManualFoodEvent) {
        when (event) {
            is ManualFoodEvent.ShareChanged -> {
                model.update { it.copy(shareRequested = event.offer, consentGiven = false, consentOpen = false) }
            }

            ManualFoodEvent.ConfirmShareConsent -> {
                model.update { it.copy(consentOpen = false, consentGiven = true) }
                save(mismatchConfirmed = true)
            }

            ManualFoodEvent.DismissShareConsent -> {
                model.update { it.copy(consentOpen = false) }
            }

            else -> {
                Unit
            }
        }
    }

    private fun ManualFoodForm.with(field: ManualFoodField, text: String): ManualFoodForm =
        when (field) {
            ManualFoodField.NAME -> copy(name = text.withoutLineBreaks())
            ManualFoodField.BRAND -> copy(brand = text.withoutLineBreaks())
            ManualFoodField.GTIN -> copy(gtin = text.withoutLineBreaks())
            ManualFoodField.KCAL -> copy(kcal = text)
            ManualFoodField.PROTEIN -> copy(protein = text)
            ManualFoodField.FAT -> copy(fat = text)
            ManualFoodField.CARBS -> copy(carbs = text)
            ManualFoodField.FIBER -> copy(fiber = text)
            ManualFoodField.SUGAR -> copy(sugar = text)
            ManualFoodField.SALT -> copy(salt = text)
            ManualFoodField.UNIT_NAME, ManualFoodField.UNIT_GRAMS -> this
        }

    private fun change(field: ManualFoodField, text: String) {
        formFlow.update { it.with(field, text) }
        model.update {
            // Any edit makes the earlier "do the macros fit" question and the macros error stale.
            it.copy(errors = it.errors - field, formError = null, mismatch = null)
        }
    }

    private fun toggleDetails() {
        viewModelScope.launch {
            val setting = detailsSetting.first()
            model.update { it.copy(detailsOverride = !(it.detailsOverride ?: setting)) }
        }
    }

    private fun openUnitEditor() {
        if (model.value.units.size < MAX_UNITS) editorFlow.value = UnitEditor()
    }

    private fun closeEditor() {
        editorFlow.value = null
        model.update { it.copy(errors = it.errors - ManualFoodField.UNIT_NAME - ManualFoodField.UNIT_GRAMS) }
    }

    private fun editUnit(field: ManualFoodField, change: (UnitEditor) -> UnitEditor) {
        if (editorFlow.value == null) return
        editorFlow.update { it?.let(change) }
        model.update { it.copy(errors = it.errors - field) }
    }

    private fun removeUnit(index: Int) {
        model.update { it.copy(units = it.units.filterIndexed { position, _ -> position != index }) }
    }

    private fun confirmUnit() {
        val editor = editorFlow.value ?: return
        val units = model.value.units
        val name = editor.name.trim()
        val grams = parseDecimal(editor.grams)
        val errors = unitErrors(editor, name, grams, units)
        if (errors.isNotEmpty() || grams == null) {
            model.update { it.copy(errors = it.errors + errors) }
        } else {
            closeEditor()
            model.update { it.copy(units = it.units + ManualUnit(name, grams)) }
        }
    }

    private fun unitErrors(
        editor: UnitEditor,
        name: String,
        grams: Double?,
        units: List<ManualUnit>,
    ): Map<ManualFoodField, FieldError> =
        buildMap {
            FormParser.textError(name, required = true)?.let { put(ManualFoodField.UNIT_NAME, it) }
            if (!containsKey(ManualFoodField.UNIT_NAME) && units.any { it.name.equals(name, ignoreCase = true) }) {
                put(ManualFoodField.UNIT_NAME, FieldError.DUPLICATE_UNIT)
            }
            when {
                editor.grams.isBlank() -> put(ManualFoodField.UNIT_GRAMS, FieldError.REQUIRED)
                grams == null -> put(ManualFoodField.UNIT_GRAMS, FieldError.NOT_A_NUMBER)
                grams <= 0.0 -> put(ManualFoodField.UNIT_GRAMS, FieldError.NOT_POSITIVE)
                grams > Limits.MAX_UNIT_GRAMS -> put(ManualFoodField.UNIT_GRAMS, FieldError.UNIT_TOO_HEAVY)
            }
        }

    private fun fixKcal() {
        val prompt = model.value.mismatch?.takeIf { it.canFix } ?: return
        formFlow.update { it.copy(kcal = prompt.suggested.toString()) }
        model.update { it.copy(mismatch = null) }
    }

    private fun save(mismatchConfirmed: Boolean) {
        val form = formFlow.value
        val parsed = FormParser.parse(form)
        val per100 = parsed.per100
        when {
            model.value.saving -> Unit
            per100 == null -> showErrors(parsed.errors)
            else -> check(per100, form, mismatchConfirmed)
        }
    }

    private fun check(
        per100: Nutrients,
        form: ManualFoodForm,
        mismatchConfirmed: Boolean,
    ) {
        val violation = NutrientPlausibility.violation(per100)
        when {
            violation != null -> showViolation(violation)
            !mismatchConfirmed && NutrientPlausibility.kcalMismatch(per100) -> askAboutKcal(per100)
            else -> store(per100, form)
        }
    }

    private fun askAboutKcal(per100: Nutrients) {
        val expected = NutrientPlausibility.expectedKcal(per100)
        val prompt =
            KcalMismatchPrompt(
                entered = per100.kcal,
                suggested = suggestedKcal(expected),
                canFix = expected >= per100.kcal,
            )
        model.update { it.copy(mismatch = prompt) }
    }

    private fun showErrors(errors: Map<ManualFoodField, FieldError>) {
        model.update {
            val reveal = if (errors.keys.any { field -> field.isDetail }) true else it.detailsOverride
            it.copy(
                errors = errors,
                formError = null,
                mismatch = null,
                detailsOverride = reveal,
                failedSaves =
                    it.failedSaves + 1,
            )
        }
    }

    private fun showViolation(violation: String) {
        val error = plausibilityError(violation)
        model.update {
            it.copy(
                errors = error?.let { (field, kind) -> mapOf(field to kind) }.orEmpty(),
                formError = FormError.MACROS_EXCEED_WEIGHT.takeIf { error == null },
                mismatch = null,
                detailsOverride = if (error?.first?.isDetail == true) true else it.detailsOverride,
                failedSaves = it.failedSaves + 1,
            )
        }
    }

    private fun store(per100: Nutrients, form: ManualFoodForm) {
        // Offering a food shows it to everyone after review: ask once before saving it that way.
        if (model.value.shareRequested && !model.value.consentGiven) {
            model.update { it.copy(consentOpen = true) }
            return
        }
        model.update { it.copy(saving = true, errors = emptyMap(), formError = null, mismatch = null) }
        val input =
            ManualFoodInput(
                name = form.name,
                brand = form.brand.ifBlank { null },
                gtin = form.gtin.ifBlank { null },
                per100 = per100,
                id = args.foodId,
                units = model.value.units.map { UnitInput(id = it.id, name = it.name, grams = it.grams) },
                shareRequested = model.value.shareRequested,
            )
        viewModelScope.launch {
            when (val result = saveFood(input)) {
                is DomainResult.Success -> effectChannel.send(ManualFoodEffect.Saved(result.value.food.id))
                is DomainResult.Failure -> showFailure(result.error.toSaveFailure())
            }
        }
    }

    private fun showFailure(failure: SaveFailure) {
        model.update {
            val reveal = if (failure.errors.keys.any { field -> field.isDetail }) true else it.detailsOverride
            it.copy(
                saving = false,
                errors = failure.errors,
                formError = failure.formError,
                detailsOverride = reveal,
                failedSaves = it.failedSaves + 1,
            )
        }
    }

    companion object {
        /** Per food, to keep the form short; the data model allows more. */
        const val MAX_UNITS = 10

        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

private fun initialForm(args: ManualFoodArgs): ManualFoodForm {
    val prefill = args.prefill ?: ManualFoodPrefill(name = args.prefillName.orEmpty())
    return ManualFoodForm(
        name = prefill.name.withoutLineBreaks().takeCodePoints(Limits.MAX_NAME_LENGTH),
        brand = prefill.brand.withoutLineBreaks().takeCodePoints(Limits.MAX_NAME_LENGTH),
        gtin = prefill.gtin.filter { it in '0'..'9' },
        kcal = prefill.kcal,
        protein = prefill.protein,
        fat = prefill.fat,
        carbs = prefill.carbs,
        fiber = prefill.fiber,
        sugar = prefill.sugar,
        salt = prefill.salt,
    )
}

private const val FIELD_FRACTION_DIGITS = 3

/** A stored number as the user would type it ("11,5", "70"); null (unknown) is an empty field. */
internal fun Double?.asField(): String =
    this?.let { NumberFormat.decimal(it, FIELD_FRACTION_DIGITS).trimEnd('0').trimEnd(',') }.orEmpty()
