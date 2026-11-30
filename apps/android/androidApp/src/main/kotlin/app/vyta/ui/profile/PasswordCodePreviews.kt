package app.vyta.ui.profile

import androidx.compose.runtime.Composable
import app.vyta.shared.presentation.profile.ChangePasswordStep
import app.vyta.shared.presentation.profile.CodeProblem
import app.vyta.shared.presentation.profile.CodeState
import app.vyta.shared.presentation.profile.PasswordFlow
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalTime

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                step = ChangePasswordStep.CODE,
                code = CodeState(digits = "4829", resendInSeconds = 45),
            ),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepWrongPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                step = ChangePasswordStep.CODE,
                code =
                    CodeState(
                        digits = "111111",
                        stale = true,
                        problem = CodeProblem.WrongCode(2),
                        resendInSeconds = 0,
                    ),
            ),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepDeadPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                step = ChangePasswordStep.CODE,
                flow = PasswordFlow.FORGOT,
                code = CodeState(problem = CodeProblem.Dead),
            ),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepNetworkPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                step = ChangePasswordStep.CODE,
                code = CodeState(digits = "482915", problem = CodeProblem.Network, resendInSeconds = 12),
            ),
            onEvent = {},
        )
    }
}

@Suppress("MagicNumber") // sample data of the previews
@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepLockedPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                step = ChangePasswordStep.CODE,
                code = CodeState(problem = CodeProblem.Locked(LocalTime(15, 40), 3600), resendInSeconds = 3600),
            ),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepFailedPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                step = ChangePasswordStep.CODE,
                code = CodeState(digits = "482915", problem = CodeProblem.Failed),
            ),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepCheckingPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(step = ChangePasswordStep.CODE, code = CodeState(digits = "482915", checking = true)),
            onEvent = {},
        )
    }
}
