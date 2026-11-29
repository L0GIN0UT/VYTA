package app.vyta.shared.presentation.profile

import app.vyta.shared.goals.GoalType
import app.vyta.shared.settings.ThemeMode
import kotlinx.datetime.LocalDate

private const val FAR_GOAL_DAYS = 300

data class AccountInfo(
    val email: String,
    val isAdmin: Boolean,
)

/** The goal card. Weights are those at calculation time: weight tracking is a separate slice. */
data class PlanSummary(
    val goalType: GoalType,
    val rateKgPerWeek: Double,
    val kcalTarget: Int,
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val weightKg: Double?,
    val targetWeightKg: Double?,
    val expectedGoalDate: LocalDate?,
    val today: LocalDate,
) {
    /** A date this far away is shown with its year ("21 марта 2027"). */
    val goalDateNeedsYear: Boolean
        get() = expectedGoalDate != null && (expectedGoalDate.toEpochDays() - today.toEpochDays()) > FAR_GOAL_DAYS
}

/** Why the sync card shows a notice after the user pressed a button. */
enum class SyncNotice { SYNC_FAILED, RETRY_FAILED }

/** The sign-out question. It exists only when something has not reached the server yet. */
sealed interface SignOutDialog {
    val unsynced: Int

    /** Online with sendable changes: "Отправить и выйти". */
    data class CanSend(
        override val unsynced: Int,
        val sendFailed: Boolean,
    ) : SignOutDialog

    data class Sending(
        override val unsynced: Int,
    ) : SignOutDialog

    /** No network: sending is impossible, the only safe answer is to stay. */
    data class Offline(
        override val unsynced: Int,
    ) : SignOutDialog

    /** Only changes the server refused: sending again would not help. */
    data class Unsendable(
        override val unsynced: Int,
    ) : SignOutDialog
}

data class ProfileUiState(
    val loaded: Boolean = false,
    val account: AccountInfo? = null,
    val plan: PlanSummary? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val alwaysShowDetails: Boolean = false,
    val sync: SyncSectionState = SyncSectionState.Synced(LastSyncAge.Never),
    val syncing: Boolean = false,
    val retrying: Boolean = false,
    val syncNotice: SyncNotice? = null,
    val signOut: SignOutDialog? = null,
)

sealed interface ProfileEvent {
    data class SelectTheme(
        val mode: ThemeMode,
    ) : ProfileEvent

    data class SetDetails(
        val enabled: Boolean,
    ) : ProfileEvent

    data object SyncNow : ProfileEvent

    data object RetryFailed : ProfileEvent

    data object EditGoal : ProfileEvent

    data object ChangePassword : ProfileEvent

    data object OpenAdmin : ProfileEvent

    data object SignOutClicked : ProfileEvent

    data object SendAndSignOut : ProfileEvent

    data object SignOutWithoutSending : ProfileEvent

    data object DismissSignOut : ProfileEvent
}

sealed interface ProfileEffect {
    data object EditGoal : ProfileEffect

    data object ChangePassword : ProfileEffect

    data object Admin : ProfileEffect
}
