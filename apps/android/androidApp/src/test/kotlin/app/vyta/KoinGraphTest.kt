package app.vyta

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.auth.StoredSession
import app.vyta.shared.auth.TokenStore
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.presentation.auth.EmailFlowKind
import app.vyta.shared.presentation.auth.EmailFlowViewModel
import app.vyta.shared.presentation.diary.CopyToArgs
import app.vyta.shared.presentation.diary.CopyToViewModel
import app.vyta.shared.presentation.diary.MealEditViewModel
import app.vyta.shared.presentation.food.ManualFoodArgs
import app.vyta.shared.presentation.food.ManualFoodViewModel
import app.vyta.shared.presentation.food.ProductCardArgs
import app.vyta.shared.presentation.food.ProductCardViewModel
import app.vyta.shared.presentation.food.SearchArgs
import app.vyta.shared.presentation.food.SearchViewModel
import app.vyta.shared.presentation.onboarding.OnboardingViewModel
import app.vyta.shared.presentation.progress.WeighInArgs
import app.vyta.shared.presentation.progress.WeighInSheetViewModel
import app.vyta.shared.presentation.scanner.ScannerArgs
import app.vyta.shared.presentation.scanner.ScannerViewModel
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.sync.AppScope
import app.vyta.shared.sync.NetworkMonitor
import app.vyta.shared.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import org.koin.core.KoinApplication
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.parameter.ParametersDefinition
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Resolves EVERY definition of the production modules. Only the three bindings that need an Android Context
 * (database driver, encrypted token store, WorkManager scheduler) are replaced by JVM fakes; everything else
 * is the real wiring, so a missing or mismatched binding fails here instead of at app start.
 *
 * Koin has no public way to list definitions, so the internal `mappings` registry is used on purpose (the
 * public `verify()` needs another dependency and cannot resolve qualified lambdas). Re-check on Koin upgrades.
 */
@OptIn(KoinInternalApi::class)
class KoinGraphTest {
    /**
     * ViewModels that take navigation arguments through `parametersOf`: type to a parameters supplier. Add an
     * entry when a feature ViewModel declares parameters; the graph test cannot invent them.
     */
    private val viewModelParams: Map<KClass<*>, ParametersDefinition> =
        mapOf(
            EmailFlowViewModel::class to { parametersOf(EmailFlowKind.REGISTER, SavedStateHandle()) },
            MealEditViewModel::class to { parametersOf(LocalDate(2026, 3, 10), "breakfast") },
            CopyToViewModel::class to { parametersOf(CopyToArgs(LocalDate(2026, 3, 10), null)) },
            SearchViewModel::class to { parametersOf(SearchArgs(null)) },
            ProductCardViewModel::class to { parametersOf(ProductCardArgs("food", LocalDate(2026, 3, 10), "lunch")) },
            ManualFoodViewModel::class to { parametersOf(ManualFoodArgs(null)) },
            ScannerViewModel::class to { parametersOf(ScannerArgs(LocalDate(2026, 3, 10), null)) },
            WeighInSheetViewModel::class to { parametersOf(WeighInArgs(null)) },
            OnboardingViewModel::class to { parametersOf(SavedStateHandle()) },
        )

    private val fakeScheduler =
        object : SyncScheduler {
            override fun requestSync() = Unit

            override fun requestSyncAfter(delaySeconds: Long) = Unit

            override fun schedulePeriodic() = Unit

            override fun cancelAll() = Unit
        }

    private val contextFreeOverrides =
        module {
            single<SqlDriver> {
                // Registers the driver for this class loader even after Robolectric tests registered it for theirs.
                Class.forName("org.sqlite.JDBC")
                JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { VytaDatabase.Schema.create(it) }
            }
            single<TokenStore> {
                object : TokenStore {
                    override suspend fun save(session: StoredSession) = Unit

                    override suspend fun load(): StoredSession? = null

                    override suspend fun clear() = Unit
                }
            }
            single<SyncScheduler> { fakeScheduler }
            single<NetworkMonitor> {
                object : NetworkMonitor {
                    override val isOnline = MutableStateFlow(true)
                }
            }
            single<SettingsStore> { InMemorySettingsStore() }
            single<app.vyta.shared.reminders.ReminderScheduler> { app.vyta.shared.reminders.NoReminderScheduler }
            single<app.vyta.shared.account.ExportFiles> { app.vyta.shared.account.NoExportFiles }
            single { app.vyta.account.CacheExportFiles(java.io.File("build/tmp/koin-graph-cache")) }
        }

    private fun app(): KoinApplication = koinApplication { modules(appModules() + contextFreeOverrides) }

    @Test
    fun everyDefinitionOfEveryProductionModuleResolves() {
        val app = app()
        try {
            val definitions = appModules().flatMap { module -> module.mappings.values.map { it.beanDefinition } }
            assertTrue(definitions.size > 40, "expected the whole graph, found ${definitions.size} definitions")
            definitions.forEach { app.koin.get<Any>(it.primaryType, it.qualifier, viewModelParams[it.primaryType]) }
            val known = definitions.map { it.primaryType }.toSet()
            assertTrue(viewModelParams.keys.all { it in known }, "viewModelParams has entries for unknown types")
            assertTrue(
                definitions.any { ViewModel::class.java.isAssignableFrom(it.primaryType.java) },
                "no ViewModel in the graph",
            )
        } finally {
            app.koin.get<CoroutineScope>(AppScope).cancel()
            app.close()
        }
    }
}
