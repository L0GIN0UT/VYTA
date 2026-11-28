package app.vyta.shared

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
import app.vyta.shared.food.SqlDelightFoodRepository
import app.vyta.shared.food.SqlDelightRecipeRepository
import app.vyta.shared.food.ToggleFavorite
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import org.koin.core.qualifier.named
import org.koin.dsl.module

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
    }.also { client -> if (apiConfig != null && sessions != null) client.installBearerRefresh(apiConfig, sessions) }

/** Qualifier of the CoroutineDispatcher used for all database work; provided by the platform module. */
val DbDispatcher = named("db")

/**
 * Platform-independent Koin bindings. Platform modules provide the database driver, HTTP engine
 * and the database CoroutineDispatcher.
 */
val sharedModule =
    module {
        single<AppClock> { SystemAppClock }
        single<IdGenerator> { UuidV7Generator(get()) }
        single { OutboxWriter(get<VytaDatabase>().outboxQueries, get(), get()) }
        single<SyncStateStore> { SqlDelightSyncStateStore(get(), get(DbDispatcher)) }
        single<LocalDataGuard> { SqlDelightLocalDataGuard(get(), get(DbDispatcher)) }
        single<FoodRepository> { SqlDelightFoodRepository(get(), get(), get(), get(DbDispatcher)) }
        single<RecipeRepository> { SqlDelightRecipeRepository(get(), get(), get(), get(DbDispatcher)) }
        single<DiaryRepository> { SqlDelightDiaryRepository(get(), get(), get(), get(), get(DbDispatcher)) }
        single<MealSlotRepository> { SqlDelightMealSlotRepository(get(), get(), get(), get(), get(DbDispatcher)) }
        factory { SaveManualFood(get(), get(), get(), get()) }
        factory { ToggleFavorite(get()) }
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
        factory { RenameMealSlot(get()) }
        factory { AddMealSlot(get()) }
        factory { SetMealSlotHidden(get()) }
        factory { ReorderMealSlots(get()) }
    }
