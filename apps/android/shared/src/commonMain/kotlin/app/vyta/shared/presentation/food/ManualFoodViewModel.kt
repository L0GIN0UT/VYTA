package app.vyta.shared.presentation.food

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.DomainResult
import app.vyta.shared.food.Limits
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.NutrientPlausibility
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.food.UnitInput
import app.vyta.shared.settings.SettingsStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Navigation argument: the name typed into the search box that found nothing. */
data class ManualFoodArgs(
    val prefillName: String?,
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
)

data class UnitEditor(
    val name: String = "",
    val grams: String = "",
)

/** The entered kcal does not fit the macros; [suggested] is what the macros add up to. */
data class KcalMismatchPrompt(
    val entered: Double,
    val suggested: Int,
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
}

sealed interface ManualFoodEffect {
    /** The food is stored; the screen opens its card. */
    data class Saved(
        val foodId: String,
    ) : ManualFoodEffect
}

private data class Model(
    val form: ManualFoodForm,
    val errors: Map<ManualFoodField, FieldError> = emptyMap(),
    val formError: FormError? = null,
    val detailsOverride: Boolean? = null,
    val units: List<ManualUnit> = emptyList(),
    val unitEditor: UnitEditor? = null,
    val mismatch: KcalMismatchPrompt? = null,
    val saving: Boolean = false,
)

@Suppress("TooManyFunctions") // one small handler per user action
class ManualFoodViewModel(
    args: ManualFoodArgs,
    private val saveFood: SaveManualFood,
    settings: SettingsStore,
) : ViewModel() {
    private val model =
        MutableStateFlow(Model(ManualFoodForm(name = args.prefillName.orEmpty().take(Limits.MAX_NAME_LENGTH))))
    private val effectChannel = Channel<ManualFoodEffect>(Channel.BUFFERED)
    private var detailsFromSetting = false

    val effects: Flow<ManualFoodEffect> = effectChannel.receiveAsFlow()

    val state: StateFlow<ManualFoodUiState> =
        combine(model, settings.settings.map { it.alwaysShowDetailedNutrients }) { current, setting ->
            detailsFromSetting = setting
            current.toUiState(setting)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            model.value.toUiState(false),
        )

    fun onEvent(event: ManualFoodEvent) {
        when (event) {
            is ManualFoodEvent.FieldChanged -> {
                change(event.field, event.text)
            }

            ManualFoodEvent.ToggleDetails -> {
                model.update { it.copy(detailsOverride = !expanded(it)) }
            }

            ManualFoodEvent.OpenUnitEditor -> {
                openUnitEditor()
            }

            ManualFoodEvent.CloseUnitEditor -> {
                model.update { it.closeEditor() }
            }

            is ManualFoodEvent.UnitNameChanged -> {
                editUnit(ManualFoodField.UNIT_NAME) { it.copy(name = event.text) }
            }

            is ManualFoodEvent.UnitGramsChanged -> {
                editUnit(ManualFoodField.UNIT_GRAMS) { it.copy(grams = event.text) }
            }

            ManualFoodEvent.ConfirmUnit -> {
                confirmUnit()
            }

            is ManualFoodEvent.RemoveUnit -> {
                model.update {
                    it.copy(
                        units =
                            it.units.filterIndexed { i, _ ->
                                i !=
                                    event.index
                            },
                    )
                }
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
        }
    }

    private fun expanded(current: Model) = current.detailsOverride ?: detailsFromSetting

    private fun ManualFoodForm.with(field: ManualFoodField, text: String): ManualFoodForm =
        when (field) {
            ManualFoodField.NAME -> copy(name = text)
            ManualFoodField.BRAND -> copy(brand = text)
            ManualFoodField.GTIN -> copy(gtin = text)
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
        model.update {
            it.copy(
                form = it.form.with(field, text),
                errors = it.errors - field,
                // Any edit makes the earlier "do the macros fit" question and the macros error stale.
                formError = null,
                mismatch = null,
            )
        }
    }

    private fun openUnitEditor() {
        model.update { if (it.units.size < MAX_UNITS) it.copy(unitEditor = UnitEditor()) else it }
    }

    private fun Model.closeEditor() =
        copy(unitEditor = null, errors = errors - ManualFoodField.UNIT_NAME - ManualFoodField.UNIT_GRAMS)

    private fun editUnit(field: ManualFoodField, change: (UnitEditor) -> UnitEditor) {
        model.update { current ->
            current.unitEditor?.let { current.copy(unitEditor = change(it), errors = current.errors - field) }
                ?: current
        }
    }

    private fun confirmUnit() {
        val current = model.value
        val editor = current.unitEditor ?: return
        val name = editor.name.trim()
        val grams = parseDecimal(editor.grams)
        val errors =
            buildMap {
                when {
                    name.isEmpty() -> {
                        put(ManualFoodField.UNIT_NAME, FieldError.REQUIRED)
                    }

                    name.length > Limits.MAX_NAME_LENGTH -> {
                        put(ManualFoodField.UNIT_NAME, FieldError.TOO_LONG)
                    }

                    current.units.any { it.name.equals(name, ignoreCase = true) } -> {
                        put(ManualFoodField.UNIT_NAME, FieldError.DUPLICATE_UNIT)
                    }
                }
                when {
                    editor.grams.isBlank() -> put(ManualFoodField.UNIT_GRAMS, FieldError.REQUIRED)
                    grams == null -> put(ManualFoodField.UNIT_GRAMS, FieldError.NOT_A_NUMBER)
                    grams <= 0.0 -> put(ManualFoodField.UNIT_GRAMS, FieldError.NOT_POSITIVE)
                    grams > Limits.MAX_UNIT_GRAMS -> put(ManualFoodField.UNIT_GRAMS, FieldError.UNIT_TOO_HEAVY)
                }
            }
        if (errors.isNotEmpty() || grams == null) {
            model.update { it.copy(errors = it.errors + errors) }
        } else {
            model.update { it.closeEditor().copy(units = it.units + ManualUnit(name, grams)) }
        }
    }

    private fun fixKcal() {
        val prompt = model.value.mismatch ?: return
        model.update { it.copy(form = it.form.copy(kcal = prompt.suggested.toString()), mismatch = null) }
    }

    private fun save(mismatchConfirmed: Boolean) {
        val current = model.value
        val parsed = FormParser.parse(current.form)
        val per100 = parsed.per100
        if (current.saving) return
        if (per100 == null) {
            showErrors(parsed.errors)
            return
        }
        val violation = NutrientPlausibility.violation(per100)
        when {
            violation != null -> {
                showViolation(violation)
            }

            !mismatchConfirmed && NutrientPlausibility.kcalMismatch(per100) -> {
                val suggested = NutrientPlausibility.expectedKcal(per100).roundToInt()
                model.update { it.copy(mismatch = KcalMismatchPrompt(per100.kcal, suggested)) }
            }

            else -> {
                store(per100, current)
            }
        }
    }

    private fun showErrors(errors: Map<ManualFoodField, FieldError>) {
        model.update {
            val reveal = if (errors.keys.any { field -> field.isDetail }) true else it.detailsOverride
            it.copy(errors = errors, formError = null, mismatch = null, detailsOverride = reveal)
        }
    }

    private fun showViolation(violation: String) {
        val error: Pair<ManualFoodField, FieldError>? =
            when (violation) {
                "kcal" -> ManualFoodField.KCAL to FieldError.KCAL_TOO_HIGH
                "protein" -> ManualFoodField.PROTEIN to FieldError.OVER_100_G
                "fat" -> ManualFoodField.FAT to FieldError.OVER_100_G
                "carbs" -> ManualFoodField.CARBS to FieldError.OVER_100_G
                "fiber" -> ManualFoodField.FIBER to FieldError.OVER_100_G
                "salt" -> ManualFoodField.SALT to FieldError.OVER_100_G
                "sugar" -> ManualFoodField.SUGAR to FieldError.SUGAR_ABOVE_CARBS
                else -> null
            }
        model.update {
            it.copy(
                errors = error?.let { (field, kind) -> mapOf(field to kind) }.orEmpty(),
                formError = FormError.MACROS_EXCEED_WEIGHT.takeIf { error == null },
                mismatch = null,
                detailsOverride = if (error?.first?.isDetail == true) true else it.detailsOverride,
            )
        }
    }

    private fun store(per100: Nutrients, current: Model) {
        model.update { it.copy(saving = true, errors = emptyMap(), formError = null, mismatch = null) }
        val form = current.form
        val input =
            ManualFoodInput(
                name = form.name,
                brand = form.brand.ifBlank { null },
                gtin = form.gtin.ifBlank { null },
                per100 = per100,
                units = current.units.map { UnitInput(name = it.name, grams = it.grams) },
            )
        viewModelScope.launch {
            when (val result = saveFood(input)) {
                is DomainResult.Success -> {
                    effectChannel.send(ManualFoodEffect.Saved(result.value.food.id))
                }

                is DomainResult.Failure -> {
                    // The form was validated first: this is a rule only the domain knows (e.g. forbidden characters).
                    model.update { it.copy(saving = false, formError = FormError.SAVE_FAILED) }
                }
            }
        }
    }

    private fun Model.toUiState(setting: Boolean) =
        ManualFoodUiState(
            form = form,
            errors = errors,
            formError = formError,
            detailsExpanded = detailsOverride ?: setting,
            units = units,
            unitEditor = unitEditor,
            mismatch = mismatch,
            saving = saving,
        )

    companion object {
        /** Per food, to keep the form short; the data model allows more. */
        const val MAX_UNITS = 10
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
