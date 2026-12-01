package app.vyta.shared

import app.vyta.shared.account.DeviceStateReset
import app.vyta.shared.account.ExportFiles
import app.vyta.shared.account.NoExportFiles
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.AuthJson
import app.vyta.shared.auth.SessionManager
import app.vyta.shared.auth.installBearerRefresh
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.SystemAppClock
import app.vyta.shared.common.UuidV7Generator
import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.SqlDelightLocalDataGuard
import app.vyta.shared.db.SqlDelightSyncStateStore
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.diary.AddDiaryEntry
import app.vyta.shared.diary.AddMealSlot
import app.vyta.shared.diary.AddWater
import app.vyta.shared.diary.CopyDiaryEntries
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.diary.MealSlotEditGate
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.diary.RenameMealSlot
import app.vyta.shared.diary.ReorderMealSlots
import app.vyta.shared.diary.SetDayCompleted
import app.vyta.shared.diary.SetMealSlotHidden
import app.vyta.shared.diary.SqlDelightDiaryRepository
import app.vyta.shared.diary.SqlDelightMealSlotRepository
import app.vyta.shared.diary.UndoWater
import app.vyta.shared.diary.UpdateDiaryEntry
import app.vyta.shared.food.ComputeRecipePer100
import app.vyta.shared.food.FoodRepository
import app.vyta.shared.food.RecipeRepository
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.food.SaveRecipe
import app.vyta.shared.food.SetCatalogSharing
import app.vyta.shared.food.SqlDelightFoodRepository
import app.vyta.shared.food.SqlDelightRecipeRepository
import app.vyta.shared.food.ToggleFavorite
import app.vyta.shared.goals.AgeOn
import app.vyta.shared.goals.ObserveCurrentPlan
import app.vyta.shared.goals.ObserveHasPlan
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.goals.ObservePlanPresence
import app.vyta.shared.goals.ObserveProfile
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.SqlDelightProfileRepository
import app.vyta.shared.sync.SyncLock
import app.vyta.shared.weight.AcceptNormSuggestion
import app.vyta.shared.weight.DeleteWeight
import app.vyta.shared.weight.DismissNormSuggestion
import app.vyta.shared.weight.IntakeHistory
import app.vyta.shared.weight.IntakeSeriesSource
import app.vyta.shared.weight.LogWeight
import app.vyta.shared.weight.NormReviewStore
import app.vyta.shared.weight.ObserveIntakeSeries
import app.vyta.shared.weight.ObserveWeightOn
import app.vyta.shared.weight.ObserveWeights
import app.vyta.shared.weight.SqlDelightIntakeHistory
import app.vyta.shared.weight.SqlDelightIntakeSeriesSource
import app.vyta.shared.weight.SqlDelightNormReviewStore
import app.vyta.shared.weight.SqlDelightWeightRepository
import app.vyta.shared.weight.SuggestNorm
import app.vyta.shared.weight.UndoAcceptNorm
import app.vyta.shared.weight.WeightRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Without timeouts a stalled connection would hold the sync lock (and the worker) indefinitely. */
const val REQUEST_TIMEOUT_MILLIS = 60_000L
const val CONNECT_TIMEOUT_MILLIS = 15_000L
const val SOCKET_TIMEOUT_MILLIS = 30_000L

/**
 * Builds the app HTTP client. When [apiConfig] and [sessions] are given, a bearer token is attached (to that
 * origin only) and a 401 triggers a
 * single-flight refresh plus one retry.
 */
fun createHttpClient(
    engine: HttpClientEngine,
    apiConfig: ApiConfig? = null,
    sessions: (() -> SessionManager)? = null,
): HttpClient =
    HttpClient(engine) {
        install(ContentNegotiation) {
            json(AuthJson)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = SOCKET_TIMEOUT_MILLIS
        }
    }.also { client -> if (apiConfig != null && sessions != null) client.installBearerRefresh(apiConfig, sessions) }

/** Qualifier of the CoroutineDispatcher used for all database work; provided by the platform module. */
val DbDispatcher = named("db")

/** Qualifier of the CoroutineDispatcher for CPU-light background coordination (sync scope). */
val DefaultDispatcher = named("default")

/**
 * Platform-independent Koin bindings. Platform modules provide the database driver, HTTP engine
 * and the database CoroutineDispatcher.
 */
val sharedModule =
    module {
        single<AppClock> { SystemAppClock }
        single<IdGenerator> { UuidV7Generator(get()) }
        single { OutboxWriter(get<VytaDatabase>().outboxQueries, get(), get()) }
        single { SyncLock() }
        single<SyncStateStore> { SqlDelightSyncStateStore(get(), get(DbDispatcher)) }
        single<ExportFiles> { NoExportFiles }
        factory { DeviceStateReset(get(), get(), get()) }
        single<LocalDataGuard> {
            SqlDelightLocalDataGuard(
                get(),
                get(DbDispatcher),
                get(),
            ) { get<DeviceStateReset>()() }
        }
        single<FoodRepository> { SqlDelightFoodRepository(get(), get(), get(), get(DbDispatcher)) }
        single<RecipeRepository> { SqlDelightRecipeRepository(get(), get(), get(), get(DbDispatcher)) }
        single<DiaryRepository> { SqlDelightDiaryRepository(get(), get(), get(), get(), get(DbDispatcher)) }
        single<MealSlotRepository> { SqlDelightMealSlotRepository(get(), get(), get(), get(), get(DbDispatcher)) }
        single { MealSlotEditGate(get(), get()) }
        single<ProfileRepository> { SqlDelightProfileRepository(get(), get(), get(DbDispatcher)) }
        factory { SavePlan(get(), get(), get()) }
        single<WeightRepository> { SqlDelightWeightRepository(get(), get(), get(), get(DbDispatcher)) }
        single<IntakeHistory> { SqlDelightIntakeHistory(get(), get(DbDispatcher), get()) }
        single<IntakeSeriesSource> { SqlDelightIntakeSeriesSource(get(), get(DbDispatcher), get()) }
        factory { ObserveIntakeSeries(get(), get(), get()) }
        factory { UndoAcceptNorm(get(), get(), get()) }
        single<NormReviewStore> { SqlDelightNormReviewStore(get(), get(DbDispatcher), get()) }
        factory { LogWeight(get(), get()) }
        factory { DeleteWeight(get()) }
        factory { ObserveWeights(get()) }
        factory { ObserveWeightOn(get()) }
        factory { SuggestNorm(get(), get(), get(), get(), get()) }
        factory { AcceptNormSuggestion(get(), get(), get()) }
        factory { DismissNormSuggestion(get(), get()) }
        factory { ObserveCurrentPlan(get(), get()) }
        factory { ObservePlanFor(get()) }
        factory { ObserveProfile(get()) }
        factory { ObserveHasPlan(get()) }
        factory { ObservePlanPresence(get(), get(), get()) }
        factory { AgeOn(get()) }
        factory { SaveManualFood(get(), get(), get(), get()) }
        factory { ToggleFavorite(get()) }
        factory { SetCatalogSharing(get(), get()) }
        factory { ComputeRecipePer100(get()) }
        factory { SaveRecipe(get(), get(), get(), get(), get()) }
        factory { AddDiaryEntry(get(), get(), get(), get(), get(), get(), get()) }
        factory { UpdateDiaryEntry(get(), get(), get(), get()) }
        factory { DeleteDiaryEntry(get()) }
        factory { CopyDiaryEntries(get(), get(), get(), get()) }
        factory { AddWater(get()) }
        factory { UndoWater(get()) }
        factory { SetDayCompleted(get()) }
        factory { ObserveDay(get()) }
        factory { RenameMealSlot(get(), get()) }
        factory { AddMealSlot(get(), get()) }
        factory { SetMealSlotHidden(get(), get()) }
        factory { ReorderMealSlots(get(), get()) }
    }
