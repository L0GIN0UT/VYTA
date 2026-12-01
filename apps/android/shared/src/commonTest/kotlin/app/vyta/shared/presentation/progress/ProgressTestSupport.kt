package app.vyta.shared.presentation.progress

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.invalid
import app.vyta.shared.common.nextUpdatedAt
import app.vyta.shared.common.today
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedGoal
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.presentation.aPlan
import app.vyta.shared.weight.AcceptedNorm
import app.vyta.shared.weight.IntakeSeriesSource
import app.vyta.shared.weight.LoggedIntake
import app.vyta.shared.weight.NormSuggestion
import app.vyta.shared.weight.NormSuggestionState
import app.vyta.shared.weight.WeightEntry
import app.vyta.shared.weight.WeightRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** The test clock's "today" (MutableClock starts on 2026-03-10 12:00 UTC). */
internal val TODAY = LocalDate(2026, 3, 10)

internal fun day(offset: Int): LocalDate = TODAY.plus(DatePeriod(days = offset))

internal fun aProfile(weightKg: Double = 80.5) =
    UserProfile(Sex.MALE, 30, LocalDate(2026, 1, 1), 180.0, weightKg, ActivityLevel.LIGHT, 1L)

/** Live profile and plan history; a plan of the same day is replaced in place, like the real repository. */
internal class FakeGoals : ProfileRepository {
    val profile = MutableStateFlow<UserProfile?>(null)
    val plans = MutableStateFlow<List<SavedPlan>>(emptyList())

    override fun observeProfile(): Flow<UserProfile?> = profile

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> =
        plans.map { list -> list.lastOrNull { it.validFrom <= date } }

    override fun observeHasAnyPlan(): Flow<Boolean> = plans.map { it.isNotEmpty() }

    override suspend fun plans(): List<SavedPlan> = plans.value

    override fun observePlans(): Flow<List<SavedPlan>> = plans

    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan {
        val existing = plans.value.firstOrNull { it.validFrom == plan.validFrom }
        val stored = existing?.let { plan.copy(id = it.id, createdAt = it.createdAt) } ?: plan
        this.profile.value = profile.copy(updatedAt = nextUpdatedAt(profile.updatedAt, this.profile.value?.updatedAt))
        plans.value = (plans.value.filter { it.validFrom != plan.validFrom } + stored).sortedBy { it.validFrom }
        return stored
    }

    override suspend fun saveIfCurrent(
        profile: UserProfile,
        plan: SavedPlan,
        basedOnPlanId: String,
        basedOnPlanUpdatedAt: Long,
        basedOnProfileUpdatedAt: Long,
    ): SavedGoal? {
        val current = plans.value.lastOrNull { it.validFrom <= plan.validFrom }
        val fresh =
            current?.id == basedOnPlanId &&
                current.updatedAt == basedOnPlanUpdatedAt &&
                this.profile.value?.updatedAt == basedOnProfileUpdatedAt
        return if (fresh) SavedGoal(save(profile, plan), this.profile.value?.updatedAt ?: profile.updatedAt) else null
    }
}

/** Live weigh-ins; counts writes so a test can prove that nothing was saved. */
internal class FakeWeights(
    private val clock: AppClock,
) : WeightRepository {
    val entries = MutableStateFlow<List<WeightEntry>>(emptyList())
    var upserts = 0
        private set

    fun seed(vararg pairs: Pair<LocalDate, Double>) {
        entries.value = pairs.map { (date, kg) -> WeightEntry(date, kg, 1L, 1L) }.sortedBy { it.date }
    }

    override fun observeAll(): Flow<List<WeightEntry>> = entries

    override fun observeLatest(): Flow<WeightEntry?> = entries.map { it.lastOrNull() }

    override suspend fun entriesUpTo(date: LocalDate): List<WeightEntry> = entries.value.filter { it.date <= date }

    override suspend fun upsert(date: LocalDate, weightKg: Double): WeightEntry {
        upserts++
        val entry = WeightEntry(date, weightKg, clock.nowMillis(), clock.nowMillis())
        entries.value = (entries.value.filter { it.date != date } + entry).sortedBy { it.date }
        return entry
    }

    override suspend fun delete(date: LocalDate): Boolean {
        val had = entries.value.any { it.date == date }
        entries.value = entries.value.filter { it.date != date }
        return had
    }
}

/** What the diary holds per day; [FakeIntake.set] feeds the live source. */
internal class FakeIntake : IntakeSeriesSource {
    private val logged = MutableStateFlow<Map<LocalDate, LoggedIntake>>(emptyMap())

    fun set(
        date: LocalDate,
        kcal: Double?,
        completed: Boolean = false,
    ) {
        logged.value = logged.value + (date to LoggedIntake(date, kcal, completed))
    }

    override fun observe(from: LocalDate, to: LocalDate): Flow<List<LoggedIntake>> =
        logged.map { all -> all.values.filter { it.date in from..to }.sortedBy { it.date } }
}

/** A plan in force from [validFrom] with a given norm. */
internal fun planOf(
    validFrom: LocalDate,
    kcal: Int,
    target: Double? = null,
) = aPlan().copy(id = "plan-$validFrom", validFrom = validFrom, kcalTarget = kcal, targetWeightKg = target)

/** A scripted domain: what [current] answers, and what accepting or undoing does. */
internal class FakeGateway(
    private val clock: AppClock,
) : NormSuggestionGateway {
    var state: NormSuggestionState = NormSuggestionState.NoPlan
    var acceptResult: ((NormSuggestion, Boolean) -> DomainResult<AcceptedNorm>)? = null
    var undoResult: DomainResult<SavedPlan> = DomainResult.Success(aPlan())
    var currentCalls = 0
        private set
    val accepts = mutableListOf<Pair<NormSuggestion, Boolean>>()
    var keeps = 0
        private set
    var undos = 0
        private set

    override suspend fun current(): NormSuggestionState {
        currentCalls++
        return state
    }

    override suspend fun accept(suggestion: NormSuggestion, allowBelowFloor: Boolean): DomainResult<AcceptedNorm> {
        accepts += suggestion to allowBelowFloor
        return acceptResult?.invoke(suggestion, allowBelowFloor) ?: invalid("not scripted")
    }

    override suspend fun undo(accepted: AcceptedNorm): DomainResult<SavedPlan> {
        undos++
        return undoResult
    }

    override suspend fun keep(): LocalDate {
        keeps++
        return clock.today().plus(DatePeriod(days = 7))
    }
}
