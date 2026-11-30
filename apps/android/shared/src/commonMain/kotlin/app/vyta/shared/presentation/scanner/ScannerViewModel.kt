package app.vyta.shared.presentation.scanner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.catalog.BarcodeLookup
import app.vyta.shared.catalog.FoundVia
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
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
    private val manualInput = ManualCodeInput(viewModelScope)

    val effects: Flow<ScannerEffect> = effectChannel.receiveAsFlow()

    val state: StateFlow<ScannerUiState> =
        combine(
            model,
            manualInput.state,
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

            ScannerEvent.OpenManualCode -> manualInput.open()

            ScannerEvent.CloseManualCode -> manualInput.close()

            is ScannerEvent.ManualCodeChanged -> manualInput.change(event.text)

            ScannerEvent.SubmitManualCode -> submitManualCode()

            is ScannerEvent.Card -> onCardEvent(event.event)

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
            val deniedBefore = settings.settings.first().cameraDeniedWithoutRationale
            model.update { current ->
                if (current.access == CameraAccess.REQUESTING) {
                    current
                } else {
                    val next =
                        CameraAccessPolicy.resolve(
                            hasCamera = event.hasCamera,
                            granted = event.granted,
                            deniedWithoutRationale = deniedBefore,
                            shouldShowRationale = event.shouldShowRationale,
                            settingsOnly = current.settingsOnly,
                        )
                    current.copy(access = next)
                }
            }
        }
    }

    private fun onPermissionRequested() {
        model.update { it.copy(access = CameraAccess.REQUESTING, requestedFrom = it.access) }
    }

    /**
     * "Refused without a rationale" is what both "don't ask again" and a dialog dismissed by a tap outside report, so
     * it is remembered (cleared on a grant) but trusted only once more: when the dialog was asked for again after a
     * refusal and still came back refused without a rationale, nothing can be shown and only the settings help.
     */
    private fun onPermissionResult(event: ScannerEvent.PermissionResult) {
        val deniedWithoutRationale = !event.granted && !event.shouldShowRationale
        val settingsOnly = deniedWithoutRationale && model.value.requestedFrom == CameraAccess.DENIED
        val next =
            when {
                event.granted -> CameraAccess.GRANTED
                settingsOnly -> CameraAccess.PERMANENTLY_DENIED
                else -> CameraAccess.DENIED
            }
        model.update { it.copy(access = next, settingsOnly = settingsOnly, cameraError = false) }
        viewModelScope.launch { settings.setCameraDeniedWithoutRationale(deniedWithoutRationale) }
    }

    // ---- reading a code ----

    private fun onScanned(outcome: ScanOutcome, fromCamera: Boolean) {
        val current = model.value
        // One read at a time: the camera may report a second code while the first one's sheet is coming up.
        if (current.sheet != SheetModel.None) return
        when (outcome) {
            is ScanOutcome.Product -> {
                if (fromCamera) effectChannel.trySend(ScannerEffect.ScanSucceeded)
                manualInput.close()
                startLookup(Target(outcome.gtin14, outcome.gtinDisplay))
            }

            is ScanOutcome.NotAProduct -> {
                manualInput.close()
                model.update { it.copy(sheet = SheetModel.NotAProduct) }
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
                detailsExpanded = false,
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

                is BarcodeLookup.Deferred -> {
                    SheetModel.Deferred(target, answer.reason)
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
        model.update {
            it.copy(
                sheet = SheetModel.None,
                portion = PortionInput(),
                saving = false,
                error = null,
                detailsExpanded = false,
            )
        }
    }

    private fun submitManualCode() {
        manualInput.submittable()?.let { onScanned(it, fromCamera = false) }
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

            ProductCardEvent.ToggleDetails -> {
                model.update { it.copy(detailsExpanded = !it.detailsExpanded) }
            }

            // The sheet has no favorites or sharing; the full card (opened from the search) does.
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
                    messages.post(
                        UserMessage.EntryLogged(
                            result.value.id,
                            slotKey,
                            preview.kcalRounded,
                            addEntry.isDayClosed(args.date),
                        ),
                    )
                    effectChannel.send(ScannerEffect.Logged)
                }

                is DomainResult.Failure -> {
                    model.update { it.copy(saving = false, error = result.error.toCardError()) }
                }
            }
        }
    }

    // ---- manual food ----

    private fun enterFoodManually() {
        val sheet = model.value.sheet
        val target = sheet.targetOrNull ?: return
        val (prefill, review) =
            if (sheet is SheetModel.NeedsReview) {
                sheet.prefill to true
            } else {
                ManualFoodPrefill(gtin = target.display) to
                    false
            }
        // The sheet stays: it is dismissed when the user is back (DismissSheet), so the camera does not read behind
        // the form and the next code cannot be taken while the form is open.
        viewModelScope.launch {
            val slotKey = effectiveSlot(args.slotKey, observeSlots().first(), clock)
            effectChannel.send(ScannerEffect.OpenManualFood(prefill, review, slotKey))
        }
    }

    // ---- state ----

    private fun render(
        m: Model,
        manual: ManualCodeState?,
        context: PortionContext,
        online: Boolean,
    ): ScannerUiState =
        ScannerUiState(
            access = m.access,
            sheet = m.sheet.toSheet { found -> ScannerSheet.Found(found.target.display, foundCard(found, m, context)) },
            manual = manual,
            offline = !online,
            cameraError = m.cameraError,
            cameraAttempt = m.cameraAttempt,
            analyzing =
                m.access == CameraAccess.GRANTED && !m.cameraError && manual == null && m.sheet == SheetModel.None,
            context =
                ScanContext(
                    slotName =
                        context.slots
                            .firstOrNull {
                                it.key ==
                                    effectiveSlot(
                                        args.slotKey,
                                        context.slots,
                                        clock,
                                    )
                            }?.name,
                    date = args.date,
                    today = clock.today(),
                ),
        )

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
        date = args.date,
        detailsExpanded = m.detailsExpanded,
        saving = m.saving,
        error = m.error,
    ).copy(source = sheet.source)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MILLIS_PER_SECOND = 1_000L

        /** A lookup that answers faster than this never shows a sheet (the code is read, the card just appears). */
        const val LOOKING_SHEET_DELAY_MILLIS = 300L

        /** The pause shown when the server did not say how long; capped so a hostile value cannot park the screen. */
        const val DEFAULT_PAUSE_SECONDS = 30L
        const val MAX_PAUSE_SECONDS = 120L
    }
}
