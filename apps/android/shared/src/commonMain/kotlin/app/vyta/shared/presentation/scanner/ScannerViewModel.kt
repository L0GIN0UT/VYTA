package app.vyta.shared.presentation.scanner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.catalog.BarcodeLookup
import app.vyta.shared.catalog.FoundVia
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.AddDiaryEntry
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.food.CardItem
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.shared.presentation.food.PortionContext
import app.vyta.shared.presentation.food.PortionInput
import app.vyta.shared.presentation.food.ProductCardError
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.buildPortionCard
import app.vyta.shared.presentation.food.cardSource
import app.vyta.shared.presentation.food.effectiveSlot
import app.vyta.shared.presentation.food.preview
import app.vyta.shared.presentation.food.stepped
import app.vyta.shared.presentation.food.toCardError
import app.vyta.shared.presentation.food.typed
import app.vyta.shared.presentation.food.withUnit
import app.vyta.shared.scanner.CameraAccess
import app.vyta.shared.scanner.CameraAccessPolicy
import app.vyta.shared.scanner.ManualCode
import app.vyta.shared.scanner.ManualCodeCheck
import app.vyta.shared.scanner.ScanOutcome
import app.vyta.shared.settings.SettingsStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The code a sheet is about: [gtin14] for the lookup, [display] is the number as printed on the pack. */
private data class Target(
    val gtin14: String,
    val display: String,
)

private sealed interface SheetModel {
    data object None : SheetModel

    /** The lookup is running; [visible] turns on after a short wait, so a fast answer never flashes a sheet. */
    data class Looking(
        val target: Target,
        val visible: Boolean,
    ) : SheetModel

    data class Found(
        val target: Target,
        val item: CardItem,
        val source: CardSource,
    ) : SheetModel

    data class NotFound(
        val target: Target,
    ) : SheetModel

    data class NeedsReview(
        val target: Target,
        val prefill: ManualFoodPrefill,
    ) : SheetModel

    data class Deferred(
        val target: Target,
    ) : SheetModel

    data object NotAProduct : SheetModel

    data class RateLimited(
        val target: Target,
        val secondsLeft: Int,
    ) : SheetModel

    data class Failed(
        val target: Target,
    ) : SheetModel
}

private data class Model(
    val access: CameraAccess = CameraAccess.CHECKING,
    val cameraError: Boolean = false,
    val cameraAttempt: Int = 0,
    val manual: ManualCodeState? = null,
    val sheet: SheetModel = SheetModel.None,
    val portion: PortionInput = PortionInput(),
    val saving: Boolean = false,
    val error: ProductCardError? = null,
)

/**
 * The barcode scanner: permission, the answer for a read code (as a sheet), manual code entry. The camera itself is
 * platform code; it reports what it reads as [ScanOutcome] (a GTIN, never the raw marking code) and what the device
 * says about the permission. Logging a found product uses the same portion rules as the product card.
 */
@Suppress("LongParameterList", "TooManyFunctions") // constructor-injected collaborators; one handler per action
class ScannerViewModel(
    private val args: ScannerArgs,
    private val clock: AppClock,
    /** Resolves a GTIN-14 (own food, cached catalog, server; may defer or be rate limited). */
    private val lookup: suspend (gtin14: String) -> BarcodeLookup,
    private val loadItem: LoadCardItem,
    observeFavoriteIds: ObserveFavoriteIds,
    private val observeSlots: ObserveLoggableSlots,
    observeBudget: ObserveDayBudget,
    private val addEntry: AddDiaryEntry,
    private val messages: UserMessages,
    private val settings: SettingsStore,
    isOnline: Flow<Boolean>,
    /** The signed-in owner of the local data: a food is "own" only when it belongs to them. */
    private val ownerOf: suspend () -> String? = { null },
) : ViewModel() {
    private val model = MutableStateFlow(Model())
    private val effectChannel = Channel<ScannerEffect>(Channel.BUFFERED)
    private var lookupJob: Job? = null
    private var countdownJob: Job? = null
    private var lengthErrorJob: Job? = null

    val effects: Flow<ScannerEffect> = effectChannel.receiveAsFlow()

    val state: StateFlow<ScannerUiState> =
        combine(
            model,
            combine(observeFavoriteIds(), observeSlots(), observeBudget(args.date), ::PortionContext),
            isOnline,
            ::render,
        ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ScannerUiState())

    fun onEvent(event: ScannerEvent) {
        when (event) {
            is ScannerEvent.CameraStatus -> {
                onCameraStatus(event)
            }

            ScannerEvent.PermissionRequested -> {
                onPermissionRequested()
            }

            is ScannerEvent.PermissionResult -> {
                onPermissionResult(event)
            }

            ScannerEvent.CameraFailed -> {
                model.update { it.copy(cameraError = true) }
            }

            ScannerEvent.RetryCamera -> {
                model.update {
                    it.copy(
                        cameraError = false,
                        cameraAttempt = it.cameraAttempt + 1,
                    )
                }
            }

            is ScannerEvent.Scanned -> {
                onScanned(event.outcome, fromCamera = true)
            }

            else -> {
                onSheetOrManualEvent(event)
            }
        }
    }

    private fun onSheetOrManualEvent(event: ScannerEvent) {
        when (event) {
            ScannerEvent.DismissSheet, ScannerEvent.CancelLookup -> dismissSheet()

            ScannerEvent.RetryLookup -> retryLookup()

            ScannerEvent.OpenManualCode -> model.update { it.copy(manual = ManualCodeState()) }

            ScannerEvent.CloseManualCode -> closeManualCode()

            is ScannerEvent.ManualCodeChanged -> onManualCodeChanged(event.text)

            ScannerEvent.SubmitManualCode -> submitManualCode()

            is ScannerEvent.Card -> onCardEvent(event.event)

            ScannerEvent.OpenDetails -> openDetails()

            ScannerEvent.EnterFoodManually -> enterFoodManually()

            // The camera and permission events are handled by [onEvent].
            else -> Unit
        }
    }

    // ---- permission ----

    private fun onCameraStatus(event: ScannerEvent.CameraStatus) {
        // While the system dialog is up the answer comes as PermissionResult; a status read now would flicker.
        if (model.value.access == CameraAccess.REQUESTING) return
        viewModelScope.launch {
            val asked = settings.settings.first().cameraPermissionAsked
            val next = CameraAccessPolicy.resolve(event.hasCamera, event.granted, asked, event.shouldShowRationale)
            model.update { if (it.access == CameraAccess.REQUESTING) it else it.copy(access = next) }
        }
    }

    private fun onPermissionRequested() {
        model.update { it.copy(access = CameraAccess.REQUESTING) }
        viewModelScope.launch { settings.setCameraPermissionAsked(true) }
    }

    private fun onPermissionResult(event: ScannerEvent.PermissionResult) {
        val next = CameraAccessPolicy.resolve(true, event.granted, asked = true, event.shouldShowRationale)
        model.update { it.copy(access = next, cameraError = false) }
    }

    // ---- reading a code ----

    private fun onScanned(outcome: ScanOutcome, fromCamera: Boolean) {
        val current = model.value
        // One read at a time: the camera may report a second code while the first one's sheet is coming up.
        if (current.sheet != SheetModel.None) return
        when (outcome) {
            is ScanOutcome.Product -> {
                if (fromCamera) effectChannel.trySend(ScannerEffect.ScanSucceeded)
                model.update { it.copy(manual = null) }
                startLookup(Target(outcome.gtin14, outcome.gtinDisplay))
            }

            is ScanOutcome.NotAProduct -> {
                model.update { it.copy(manual = null, sheet = SheetModel.NotAProduct) }
            }
        }
    }

    private fun startLookup(target: Target) {
        lookupJob?.cancel()
        countdownJob?.cancel()
        model.update {
            it.copy(
                sheet = SheetModel.Looking(target, visible = false),
                portion = PortionInput(),
                error = null,
            )
        }
        lookupJob =
            viewModelScope.launch {
                val reveal =
                    launch {
                        delay(LOOKING_SHEET_DELAY_MILLIS)
                        model.update { m ->
                            (m.sheet as? SheetModel.Looking)?.let { m.copy(sheet = it.copy(visible = true)) }
                                ?: m
                        }
                    }
                val answer = lookup(target.gtin14)
                reveal.cancel()
                show(target, answer)
            }
    }

    private suspend fun show(target: Target, answer: BarcodeLookup) {
        val sheet =
            when (answer) {
                is BarcodeLookup.Found -> {
                    foundSheet(target, answer)
                }

                is BarcodeLookup.NeedsReview -> {
                    SheetModel.NeedsReview(
                        target,
                        answer.draft.toManualFoodPrefill(target.display),
                    )
                }

                BarcodeLookup.NotFound -> {
                    SheetModel.NotFound(target)
                }

                BarcodeLookup.Deferred -> {
                    SheetModel.Deferred(target)
                }

                is BarcodeLookup.RateLimited -> {
                    SheetModel.RateLimited(target, pauseSeconds(answer.retryAfterSeconds))
                }

                BarcodeLookup.Failed -> {
                    SheetModel.Failed(target)
                }
            }
        model.update { it.copy(sheet = sheet) }
        if (sheet is SheetModel.RateLimited) startCountdown()
    }

    private suspend fun foundSheet(target: Target, answer: BarcodeLookup.Found): SheetModel =
        when (val loaded = loadItem(answer.food.id)) {
            is DomainResult.Success -> {
                val source = if (answer.via == FoundVia.OWN) CardSource.OWN else answer.food.cardSource(ownerOf())
                SheetModel.Found(target, loaded.value, source)
            }

            is DomainResult.Failure -> {
                SheetModel.Failed(target)
            }
        }

    private fun pauseSeconds(retryAfter: Long?): Int =
        (retryAfter ?: DEFAULT_PAUSE_SECONDS).coerceIn(1L, MAX_PAUSE_SECONDS).toInt()

    private fun startCountdown() {
        countdownJob?.cancel()
        countdownJob =
            viewModelScope.launch {
                while (true) {
                    delay(MILLIS_PER_SECOND)
                    val left = (model.value.sheet as? SheetModel.RateLimited)?.secondsLeft ?: return@launch
                    if (left <= 0) return@launch
                    model.update { m ->
                        (m.sheet as? SheetModel.RateLimited)?.let {
                            m.copy(
                                sheet =
                                    it.copy(
                                        secondsLeft =
                                            left - 1,
                                    ),
                            )
                        }
                            ?: m
                    }
                }
            }
    }

    private fun retryLookup() {
        val sheet = model.value.sheet
        val target =
            when (sheet) {
                is SheetModel.RateLimited -> sheet.target.takeIf { sheet.secondsLeft == 0 }
                is SheetModel.Failed -> sheet.target
                else -> null
            } ?: return
        startLookup(target)
    }

    private fun dismissSheet() {
        lookupJob?.cancel()
        countdownJob?.cancel()
        model.update { it.copy(sheet = SheetModel.None, portion = PortionInput(), saving = false, error = null) }
    }

    // ---- manual code ----

    private fun closeManualCode() {
        lengthErrorJob?.cancel()
        model.update { it.copy(manual = null) }
    }

    private fun onManualCodeChanged(text: String) {
        val code = ManualCode.sanitize(text)
        lengthErrorJob?.cancel()
        val check = ManualCode.check(code)
        model.update {
            it.copy(
                manual =
                    ManualCodeState(
                        code,
                        error =
                            if (check ==
                                ManualCodeCheck.BadChecksum
                            ) {
                                ManualCodeError.CHECKSUM
                            } else {
                                null
                            },
                    ),
            )
        }
        // "Нужно 8, 12, 13 или 14 цифр" only once the typing paused: halfway through a code it would just nag.
        if (check == ManualCodeCheck.BadLength) {
            lengthErrorJob =
                viewModelScope.launch {
                    delay(LENGTH_ERROR_DELAY_MILLIS)
                    model.update { m ->
                        m.manual?.takeIf { it.code == code }?.let {
                            m.copy(
                                manual = it.copy(error = ManualCodeError.LENGTH),
                            )
                        }
                            ?: m
                    }
                }
        }
    }

    private fun submitManualCode() {
        val code = model.value.manual?.code ?: return
        val check = ManualCode.check(code) as? ManualCodeCheck.Valid ?: return
        onScanned(check.outcome, fromCamera = false)
    }

    // ---- found sheet ----

    private fun foundItem(): CardItem? = (model.value.sheet as? SheetModel.Found)?.item

    private fun onCardEvent(event: ProductCardEvent) {
        val item = foundItem() ?: return
        when (event) {
            is ProductCardEvent.Step -> {
                model.update { it.copy(portion = it.portion.stepped(item, event.direction)) }
            }

            is ProductCardEvent.QuantityChanged -> {
                model.update {
                    it.copy(
                        portion = it.portion.typed(item, event.value),
                    )
                }
            }

            is ProductCardEvent.UnitSelected -> {
                model.update { it.copy(portion = it.portion.withUnit(event.unitId)) }
            }

            is ProductCardEvent.SlotSelected -> {
                model.update {
                    it.copy(
                        portion = it.portion.copy(slotKey = event.slotKey),
                    )
                }
            }

            ProductCardEvent.Save -> {
                save(item)
            }

            // The sheet has no favorites, details or sharing; the full card (Подробнее) does.
            else -> {
                Unit
            }
        }
    }

    private fun save(item: CardItem) {
        // Claimed on the latest model, not on the rendered state: a second tap before the first one is rendered
        // finds `saving` already set.
        val claimed = model.getAndUpdate { if (it.saving) it else it.copy(saving = true, error = null) }
        if (claimed.saving) return
        viewModelScope.launch {
            val (portion, preview) = claimed.portion.preview(item)
            if (preview == null) {
                model.update { it.copy(saving = false) }
                return@launch
            }
            val slotKey = effectiveSlot(claimed.portion.slotKey ?: args.slotKey, observeSlots().first(), clock)
            val request = AddEntryRequest(args.date, slotKey, EntryTarget.OfFood(item.id), portion)
            when (val result = addEntry(request)) {
                is DomainResult.Success -> {
                    messages.post(UserMessage.EntryLogged(result.value.id, slotKey, preview.kcalRounded))
                    effectChannel.send(ScannerEffect.Logged)
                }

                is DomainResult.Failure -> {
                    model.update { it.copy(saving = false, error = result.error.toCardError()) }
                }
            }
        }
    }

    private fun openDetails() {
        val found = model.value.sheet as? SheetModel.Found ?: return
        viewModelScope.launch {
            val slotKey = effectiveSlot(model.value.portion.slotKey ?: args.slotKey, observeSlots().first(), clock)
            effectChannel.send(ScannerEffect.OpenCard(found.item.id, slotKey))
        }
    }

    // ---- manual food ----

    private fun enterFoodManually() {
        val (prefill, review) =
            when (val sheet = model.value.sheet) {
                is SheetModel.NeedsReview -> sheet.prefill to true
                is SheetModel.NotFound -> ManualFoodPrefill(gtin = sheet.target.display) to false
                is SheetModel.Deferred -> ManualFoodPrefill(gtin = sheet.target.display) to false
                is SheetModel.RateLimited -> ManualFoodPrefill(gtin = sheet.target.display) to false
                is SheetModel.Failed -> ManualFoodPrefill(gtin = sheet.target.display) to false
                else -> return
            }
        // The form is the next screen; coming back, the scanner is ready for the next code.
        dismissSheet()
        viewModelScope.launch {
            val slotKey = effectiveSlot(args.slotKey, observeSlots().first(), clock)
            effectChannel.send(ScannerEffect.OpenManualFood(prefill, review, slotKey))
        }
    }

    // ---- state ----

    private fun render(
        m: Model,
        context: PortionContext,
        online: Boolean,
    ): ScannerUiState {
        val sheet = m.sheet
        return ScannerUiState(
            access = m.access,
            sheet = sheetState(sheet, m, context),
            manual = m.manual,
            offline = !online,
            cameraError = m.cameraError,
            cameraAttempt = m.cameraAttempt,
            analyzing =
                m.access == CameraAccess.GRANTED && !m.cameraError && m.manual == null && sheet == SheetModel.None,
        )
    }

    private fun sheetState(
        sheet: SheetModel,
        m: Model,
        context: PortionContext,
    ): ScannerSheet =
        when (sheet) {
            SheetModel.None -> {
                ScannerSheet.None
            }

            is SheetModel.Looking -> {
                if (sheet.visible) {
                    ScannerSheet.Looking(
                        sheet.target.display,
                    )
                } else {
                    ScannerSheet.None
                }
            }

            is SheetModel.Found -> {
                ScannerSheet.Found(sheet.target.display, foundCard(sheet, m, context))
            }

            is SheetModel.NotFound -> {
                ScannerSheet.NotFound(sheet.target.display)
            }

            is SheetModel.NeedsReview -> {
                ScannerSheet.NeedsReview(sheet.target.display)
            }

            is SheetModel.Deferred -> {
                ScannerSheet.Deferred(sheet.target.display)
            }

            SheetModel.NotAProduct -> {
                ScannerSheet.NotAProduct
            }

            is SheetModel.RateLimited -> {
                ScannerSheet.RateLimited(sheet.target.display, sheet.secondsLeft)
            }

            is SheetModel.Failed -> {
                ScannerSheet.Failed(sheet.target.display)
            }
        }

    private fun foundCard(
        sheet: SheetModel.Found,
        m: Model,
        context: PortionContext,
    ) = buildPortionCard(
        item = sheet.item,
        input = m.portion,
        context = context,
        wantedSlot = args.slotKey,
        clock = clock,
        detailsExpanded = false,
        saving = m.saving,
        error = m.error,
    ).copy(source = sheet.source)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MILLIS_PER_SECOND = 1_000L

        /** A lookup that answers faster than this never shows a sheet (the code is read, the card just appears). */
        const val LOOKING_SHEET_DELAY_MILLIS = 300L

        /** A typed code of a wrong length is reported after this pause in typing. */
        const val LENGTH_ERROR_DELAY_MILLIS = 1_000L

        /** The pause shown when the server did not say how long; capped so a hostile value cannot park the screen. */
        const val DEFAULT_PAUSE_SECONDS = 30L
        const val MAX_PAUSE_SECONDS = 120L
    }
}
