package app.vyta

import android.app.Application
import app.vyta.shared.androidSharedModule
import app.vyta.shared.sharedModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class VytaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@VytaApplication)
            modules(sharedModule, androidSharedModule)
        }
    }
}
