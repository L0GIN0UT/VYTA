package app.vyta.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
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
    @Config(qualifiers = "w411dp-h800dp")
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
    fun theSendingStateReplacesThePrimaryActionAndDisablesTheDestructiveOne() {
        compose.setContent {
            VytaTheme {
                VytaConfirmDialogContent(
                    title = "Выйти из аккаунта?",
                    message = "Отправляем 3 изменения.",
                    primary = VytaDialogAction("Отправить и выйти") {},
                    destructive = VytaDialogAction("Выйти без отправки") {},
                    cancel = VytaDialogAction("Отмена") {},
                    sending = VytaDialogSending("Отправляем…"),
                )
            }
        }

        compose.onNodeWithText("Отправляем…").assertExists()
        compose.onAllNodesWithText("Отправить и выйти").assertCountEquals(0)
        compose.onNodeWithText("Выйти без отправки").assertIsNotEnabled()
        compose
            .onNodeWithText("Выйти без отправки")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Отправляем…"))
    }

    @Test
    fun aDisabledButtonSpeaksItsReason() {
        compose.setContent {
            VytaTheme {
                VytaPrimaryButton(
                    text = "Записать",
                    onClick = {},
                    enabled = false,
                    disabledReason = "Укажите вес порции",
                )
            }
        }

        compose
            .onNodeWithText("Записать")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Укажите вес порции"))
    }

    @Test
    fun errorBannerIsAnAssertiveLiveRegion() {
        compose.setContent { VytaTheme { VytaBanner(text = "Нет связи", tone = VytaBannerTone.Error) } }

        compose
            .onNode(
                SemanticsMatcher("assertive region") {
                    it.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Assertive
                },
            ).assertExists()
    }

    @Test
    @Config(qualifiers = "w411dp-h800dp")
    fun theDockShowsIconsOnlyWithASpokenNameWhenTheFontIsLarge() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                VytaTheme {
                    VytaDock(
                        onScan = {},
                        onPhoto = {},
                        onSearch = {},
                        photoLabel = "Фото",
                        searchLabel = "Поиск",
                        photoDescription = "Фото еды",
                        searchDescription = "Поиск продукта",
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("Фото еды").assertHeightIsAtLeast(52.dp)
        compose.onNodeWithContentDescription("Поиск продукта").assertHeightIsAtLeast(52.dp)
        compose.onAllNodesWithText("Фото").assertCountEquals(0)
    }

    @Test
    fun withoutRepeatANarrowCardPutsTheAddActionBelowTheTitle() {
        compose.setContent {
            VytaTheme {
                VytaEmptyMealCard(
                    title = "Перекус",
                    hint = null,
                    actionLabel = "Добавить",
                    actionDescription = "Добавить перекус",
                    onAdd = {},
                )
            }
        }

        val title = compose.onNodeWithText("Перекус").getBoundsInRoot()
        val action = compose.onNodeWithText("Добавить").getBoundsInRoot()
        assertTrue(action.top >= title.bottom, "the action must sit below the title on a narrow screen")
    }

    @Test
    fun confirmDialogOffersACancelAndANamedAction() {
        val taps = mutableListOf<String>()
        compose.setContent {
            VytaTheme {
                VytaConfirmDialogContent(
                    title = "Удалить запись?",
                    message = "Овсянка исчезнет.",
                    primary = null,
                    destructive = VytaDialogAction("Удалить") { taps += "confirm" },
                    cancel = VytaDialogAction("Отмена") { taps += "dismiss" },
                )
            }
        }

        compose.onNodeWithText("Отмена").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Удалить").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(listOf("dismiss", "confirm"), taps)
    }
}
