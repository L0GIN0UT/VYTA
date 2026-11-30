package app.vyta

import app.vyta.shared.androidSharedModule
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.authModule
import app.vyta.shared.catalog.catalogModule
import app.vyta.shared.presentation.presentationModules
import app.vyta.shared.sharedModule
import app.vyta.shared.sync.AppVersionName
import app.vyta.shared.sync.syncModule
import org.koin.core.module.Module
import org.koin.dsl.module

/** App-level bindings that need the build configuration. */
val appModule =
    module {
        single { ApiConfig(BuildConfig.API_BASE_URL) }
        // Name and code: a rebuild with the same name but a new code is also an upgrade.
        single(AppVersionName) { "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}" }
    }

/** Every production module, in override order; the single source for the app and the graph test. */
fun appModules(): List<Module> =
    listOf(sharedModule, androidSharedModule, authModule, syncModule, catalogModule, appModule) + presentationModules()
