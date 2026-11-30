package app.vyta.ui.scanner

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.shared.scanner.ScanOutcome
import app.vyta.shared.settings.SettingsStore
import app.vyta.testing.FakeScannerCameraHost
import app.vyta.testing.TestApp
import app.vyta.ui.VytaApp
import app.vyta.ui.food.FoodTags
import app.vyta.ui.nav.DiaryRoute
import app.vyta.ui.nav.ScannerRoute
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The scanner on the real graph (in-memory database, real ViewModels, a fake camera): diary -> scan -> found ->
 * record, and the way through the permission states to a typed code. The test clock is 12:00 on 2026-03-10.
 */
@RunWith(RobolectricTestRunner::class)
class ScannerJourneyTest {
    @get:Rule
    val compose = createComposeRule()

    private val date = LocalDate(2026, 3, 10)
    private lateinit var nav: NavHostController
    private var taps = 0
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val camera get() = TestApp.get<FakeScannerCameraHost>()

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    @Before
    fun start() {
        TestApp.boot()
        compose.setContent {
            nav = rememberNavController()
            VytaTheme { VytaApp(AppDestination.Main, TestApp.get<UserMessages>().messages, navController = nav) }
        }
        compose.waitForIdle()
    }

    private fun deviceHasCamera(permissionGranted: Boolean) {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        if (permissionGranted) shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
    }

    private fun seedYogurt() =
        runBlocking {
            val input = ManualFoodInput(name = "Йогурт греческий", gtin = GTIN, per100 = Nutrients(66.0, 7.0, 2.0, 5.0))
            when (val result = TestApp.get<SaveManualFood>()(input)) {
                is DomainResult.Success -> result.value.food
                is DomainResult.Failure -> fail("seed failed: ${result.error}")
            }
        }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun tap(tag: String) {
        taps++
        compose.onNodeWithTag(tag).performClick()
    }

    private fun tapDockScan() {
        taps++
        compose.onNode(hasText(text(R.string.dock_scan))).performClick()
    }

    private fun entries() = runBlocking { TestApp.get<DiaryRepository>().entries(date) }

    private fun assertBackOnDiary() {
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            nav.currentDestination?.hasRoute<DiaryRoute>() == true
        }
    }

    @Test
    fun aKnownProductIsLoggedInTwoTapsFromTheDiary() {
        deviceHasCamera(permissionGranted = true)
        seedYogurt()

        // Tap 1 is the scan button of the diary dock; the camera reads the code by itself.
        tapDockScan()
        waitForTag(ScannerTags.VIEWFINDER)
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            camera.isAnalyzing
        }
        compose.runOnIdle { camera.read(ScanOutcome.Product(GTIN14, GTIN)) }
        waitForTag(ScannerTags.SHEET_FOUND)
        compose.onAllNodesWithTag(ScannerTags.SHEET_LOOKING).assertCountEquals(0)

        // Tap 2 is "Записать".
        tap(FoodTags.PRODUCT_RECORD)
        assertBackOnDiary()

        assertTrue(taps <= MAX_TAPS, "took $taps taps")
        val entry = entries().single()
        assertEquals(MealSlotKeys.LUNCH, entry.mealSlot)
        assertEquals(100.0, entry.grams)
    }

    @Test
    fun readingStopsWhileASheetIsUp() {
        deviceHasCamera(permissionGranted = true)
        seedYogurt()
        compose.runOnIdle { nav.navigate(ScannerRoute(date.toString(), MealSlotKeys.DINNER)) }
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            camera.isAnalyzing
        }

        compose.runOnIdle { camera.read(ScanOutcome.Product(GTIN14, GTIN)) }
        waitForTag(ScannerTags.SHEET_FOUND)
        assertEquals(false, camera.isAnalyzing)

        compose.runOnIdle { nav.popBackStack() }
        assertBackOnDiary()
    }

    @Test
    fun aRefusedPermissionLeadsToATypedCodeAndTheProductIsStillLogged() {
        deviceHasCamera(permissionGranted = false)
        seedYogurt()
        runBlocking { TestApp.get<SettingsStore>().setCameraDeniedWithoutRationale(true) }

        tapDockScan()
        // The last request ended refused with no dialog: explained first, "Разрешить" asks once more.
        waitForTag(ScannerTags.STATUS_PERMISSION)
        tap(ScannerTags.STATUS_MANUAL)
        waitForTag(ScannerTags.MANUAL_FIELD)
        compose.onNode(hasSetTextAction()).performTextInput(GTIN)
        settle()
        tap(ScannerTags.MANUAL_FIND)
        waitForTag(ScannerTags.SHEET_FOUND)
        tap(FoodTags.PRODUCT_RECORD)
        assertBackOnDiary()

        assertEquals(1, entries().size)
    }

    @Test
    fun aPhoneWithoutACameraOffersOnlyManualEntry() {
        compose.runOnIdle { nav.navigate(ScannerRoute(date.toString(), null)) }
        waitForTag(ScannerTags.STATUS_NO_CAMERA)

        compose.onAllNodesWithTag(ScannerTags.STATUS_MANUAL).assertCountEquals(0)
        tap(ScannerTags.STATUS_PRIMARY)
        waitForTag(ScannerTags.MANUAL_FIELD)
    }

    @Test
    fun comingBackFromTheManualFormShowsTheCameraWithoutASheetAndReadsOnlyOnceResumed() {
        deviceHasCamera(permissionGranted = true)
        compose.runOnIdle { nav.navigate(ScannerRoute(date.toString(), MealSlotKeys.SNACK)) }
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            camera.isAnalyzing
        }

        compose.runOnIdle { camera.read(ScanOutcome.Product(GTIN14, GTIN)) }
        // The test network answers 503: the code is kept for later, and the user may type the product in.
        waitForTag(ScannerTags.SHEET_DEFERRED)
        compose.onNodeWithTag(ScannerTags.SHEET_SECONDARY).performScrollTo().performClick()
        waitForTag(FoodTags.MANUAL_SAVE)
        compose.onNode(hasText(GTIN)).assertExists()
        assertEquals(false, camera.isAnalyzing, "nothing is read behind the form")

        compose.runOnIdle { nav.popBackStack() }
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodesWithTag(ScannerTags.VIEWFINDER).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            camera.isAnalyzing
        }
        compose.onAllNodesWithTag(ScannerTags.SHEET).assertCountEquals(0)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val MAX_TAPS = 3
        const val GTIN = "4006381333931"
        const val GTIN14 = "04006381333931"
    }
}
