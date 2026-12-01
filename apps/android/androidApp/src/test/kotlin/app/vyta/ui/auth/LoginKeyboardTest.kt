package app.vyta.ui.auth

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.vyta.shared.presentation.auth.LoginUiState
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LoginKeyboardTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(keyboardUp: Boolean) {
        compose.setContent {
            VytaTheme { LoginScreen(LoginUiState(), {}, {}, {}, {}, keyboardUp = keyboardUp) }
        }
    }

    @Test
    fun withTheKeyboardUpTheDockIsThePrimaryButtonAlone() {
        show(keyboardUp = true)

        compose.onNodeWithTag(AuthTags.LOGIN_SUBMIT).assertExists()
        compose.onNodeWithTag(AuthTags.LOGIN_NO_ACCOUNT).assertDoesNotExist()
    }

    @Test
    fun withoutTheKeyboardTheRegisterLinkIsThere() {
        show(keyboardUp = false)

        compose.onNodeWithTag(AuthTags.LOGIN_NO_ACCOUNT).assertExists()
    }
}
