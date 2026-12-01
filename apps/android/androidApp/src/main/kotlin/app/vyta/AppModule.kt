package app.vyta

import app.vyta.account.CacheExportFiles
import app.vyta.reminders.WorkManagerReminderScheduler
import app.vyta.shared.account.ExportFiles
import app.vyta.shared.androidSharedModule
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.authModule
import app.vyta.shared.catalog.catalogModule
import app.vyta.shared.presentation.presentationModules
import app.vyta.shared.reminders.ReminderScheduler
import app.vyta.shared.sharedModule
import app.vyta.shared.sync.AppScope
import app.vyta.shared.sync.AppVersionName
import app.vyta.shared.sync.syncModule
import app.vyta.ui.progress.WeighInOutcomes
import app.vyta.ui.scanner.CameraXScannerHost
import app.vyta.ui.scanner.ScannerCameraHost
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

/** App-level bindings that need the build configuration. */
val appModule =
    module {
        single { ApiConfig(BuildConfig.API_BASE_URL) }
        // Name and code: a rebuild with the same name but a new code is also an upgrade.
        single(AppVersionName) { "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}" }
        single<ReminderScheduler> { WorkManagerReminderScheduler(androidContext(), get()) }
        single { CacheExportFiles(androidContext().cacheDir) }
        single<ExportFiles> { get<CacheExportFiles>() }
        single { WeighInOutcomes(get(AppScope), get()) }
    }

/** The camera scanner's platform part: the live camera with zxing-cpp. Tests replace it with a fake. */
val scannerModule =
    module {
        single<ScannerCameraHost> { CameraXScannerHost() }
    }

/** Every production module, in override order; the single source for the app and the graph test. */
fun appModules(): List<Module> =
    listOf(sharedModule, androidSharedModule, authModule, syncModule, catalogModule, appModule, scannerModule) +
        presentationModules()
