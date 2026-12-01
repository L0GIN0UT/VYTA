package app.vyta.ui.scanner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.vyta.R
import app.vyta.shared.presentation.scanner.ManualCodeError
import app.vyta.shared.presentation.scanner.ManualCodeState
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/**
 * Typing a product code by hand: for a code the camera cannot read, a phone without a camera, a refused permission.
 * The system number keyboard is used (it is accessible and remembers the user's settings); the same rules as the
 * camera apply (8, 12, 13 or 14 digits and the check digit). Stateless.
 */
@Composable
fun ManualCodeScreen(
    state: ManualCodeState,
    onChange: (String) -> Unit,
    onFind: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).imePadding()
                .testTag(ScannerTags.MANUAL_SCREEN),
    ) {
        VytaTopBar(onBack = onBack, backDescription = stringResource(R.string.scanner_code_back))
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VytaSpacing.L),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
        ) {
            Text(
                stringResource(R.string.scanner_code_title),
                style = MaterialTheme.typography.headlineLarge,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            VytaTextField(
                value = state.code,
                onValueChange = onChange,
                label = stringResource(R.string.scanner_code_field),
                errorText = state.error?.text(state.code),
                supportingText = stringResource(R.string.scanner_code_helper),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (state.canSubmit) onFind() }),
                valueStyle =
                    MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        // Tabular figures: the digits do not jitter while typing.
                        fontFeatureSettings = "tnum",
                    ),
                modifier = Modifier.focusRequester(focus).testTag(ScannerTags.MANUAL_FIELD),
            )
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .reportsBottomObstruction()
                    .navigationBarsPadding()
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
        ) {
            VytaPrimaryButton(
                text = stringResource(R.string.scanner_code_find),
                onClick = onFind,
                enabled = state.canSubmit,
                disabledReason = stringResource(R.string.scanner_code_disabled),
                modifier = Modifier.fillMaxWidth().testTag(ScannerTags.MANUAL_FIND),
            )
        }
    }
}

@Composable
private fun ManualCodeError.text(typed: String): String =
    when (this) {
        ManualCodeError.LENGTH -> stringResource(R.string.manual_error_gtin_length, typed.count { it.isDigit() })
        ManualCodeError.CHECKSUM -> stringResource(R.string.manual_error_gtin_checksum)
    }
