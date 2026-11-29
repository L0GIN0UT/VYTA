package app.vyta.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class FormComponentsTest {
    @get:Rule
    val compose = createComposeRule()

    private var shown by mutableStateOf(false)
    private var password by mutableStateOf("secret123")

    @Test
    fun theFieldExposesItsLabelAndTheErrorToAccessibility() {
        compose.setContent {
            VytaTheme {
                VytaTextField(value = "x", onValueChange = {}, label = "Пароль", errorText = "Слишком короткий")
            }
        }

        compose
            .onNodeWithContentDescription("Пароль")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        compose.onNodeWithText("Слишком короткий").assertExists()
    }

    @Test
    fun passwordIsMaskedUntilTheToggleIsSwitched() {
        compose.setContent {
            VytaTheme {
                VytaTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "Пароль",
                    passwordToggle = VytaPasswordToggle(shown, "Показать пароль", "Скрыть пароль") { shown = !shown },
                )
            }
        }

        // A masked field exposes its visual text; an unmasked one only the editable text.
        fun visibleText(): String {
            val config = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config
            return config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                ?: config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        }

        assertTrue(visibleText().all { it == '•' }, "the password must be masked, was: ${visibleText()}")

        compose.onNodeWithContentDescription("Показать пароль").performClick()

        assertEquals("secret123", visibleText())
        compose.onNodeWithContentDescription("Скрыть пароль").assertExists()
    }

    @Test
    fun trailingActionIsA48dpTarget() {
        var cleared = 0
        compose.setContent {
            VytaTheme {
                VytaTextField(
                    value = "борщ",
                    onValueChange = {},
                    label = "Название",
                    trailingAction = VytaFieldAction(app.vyta.R.drawable.ic_ph_x, "Очистить") { cleared++ },
                )
            }
        }

        compose.onNodeWithContentDescription("Очистить").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(1, cleared)
    }

    @Test
    fun bannerIsALiveRegionAndItsActionWorks() {
        var retried = 0
        compose.setContent {
            VytaTheme {
                VytaBanner(
                    text = "Нет сети",
                    title = "Не все записи отправлены",
                    action = VytaBannerAction("Повторить") { retried++ },
                )
            }
        }

        compose
            .onNodeWithText("Не все записи отправлены", useUnmergedTree = true)
            .assertExists()
        compose
            .onNode(
                SemanticsMatcher("live region") {
                    it.config.getOrNull(SemanticsProperties.LiveRegion) ==
                        LiveRegionMode.Polite
                },
            ).assertExists()
        compose.onNodeWithText("Повторить").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, retried)
    }

    @Test
    fun dockReportsEachActionAndKeepsTargetsLarge() {
        val taps = mutableListOf<String>()
        compose.setContent {
            VytaTheme {
                VytaDock(
                    onScan = { taps += "scan" },
                    onPhoto = { taps += "photo" },
                    onSearch = { taps += "search" },
                    scanLabel = "Сканировать",
                    photoLabel = "Фото",
                    searchLabel = "Поиск",
                )
            }
        }

        listOf("Сканировать", "Фото", "Поиск").forEach {
            compose.onNodeWithText(it).assertHeightIsAtLeast(52.dp).performClick()
        }

        assertEquals(listOf("scan", "photo", "search"), taps)
    }

    @Test
    fun topBarBackButtonIsLabelledAndLarge() {
        var backs = 0
        compose.setContent {
            VytaTheme { VytaTopBar(onBack = { backs++ }, title = "Овсянка", backDescription = "Назад") }
        }

        compose.onNodeWithContentDescription("Назад").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(1, backs)
    }

    @Test
    fun repeatActionOfAnEmptySlotIsSeparateFromOpeningTheAddFlow() {
        val taps = mutableListOf<String>()
        compose.setContent {
            VytaTheme {
                VytaEmptyMealCard(
                    title = "Ужин",
                    hint = "Вчера: гречка",
                    actionLabel = "Добавить",
                    actionDescription = "Добавить ужин",
                    onAdd = { taps += "add" },
                    repeat = VytaRepeatAction("Повторить", "Повторить вчерашний ужин") { taps += "repeat" },
                )
            }
        }

        compose.onNodeWithContentDescription("Повторить вчерашний ужин").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Ужин").performClick()

        assertEquals(listOf("repeat", "add"), taps)
    }

    @Test
    fun confirmDialogOffersACancelAndANamedAction() {
        val taps = mutableListOf<String>()
        compose.setContent {
            VytaTheme {
                VytaConfirmDialogContent(
                    title = "Удалить запись?",
                    message = "Овсянка исчезнет.",
                    confirmLabel = "Удалить",
                    dismissLabel = "Отмена",
                    onConfirm = { taps += "confirm" },
                    onDismiss = { taps += "dismiss" },
                )
            }
        }

        compose.onNodeWithText("Отмена").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Удалить").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(listOf("dismiss", "confirm"), taps)
    }
}
