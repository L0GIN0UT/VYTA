package app.vyta.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.vyta.R
import app.vyta.ui.components.VytaButtonSize
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val LARGE_FONT_SCALE = 1.5f

/** First screen of the signed-out app: what VYTA does and the two ways in. Registration is invite-only. */
@Composable
fun WelcomeScreen(
    onHaveInvite: () -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal),
                ),
    ) {
        // Centred while it fits, scrolling when it does not: the scrolling column gets at least the available height.
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = VytaSpacing.Xl, vertical = VytaSpacing.Xxl),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.L, Alignment.CenterVertically),
            ) {
                PlateMark(
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    plateSize = if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) PlateSizeCompact else PlateSize,
                )
                Text(
                    text = stringResource(R.string.welcome_title),
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.welcome_body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.sec,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        HorizontalDivider(color = colors.dockLine)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VytaSpacing.Screen)
                    .padding(top = VytaSpacing.Xl, bottom = VytaSpacing.L),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Extra air below the note: it belongs to the buttons' block, not to the divider above it.
            Text(
                text = stringResource(R.string.welcome_invite_only),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = VytaSpacing.Xs),
            )
            VytaPrimaryButton(
                text = stringResource(R.string.welcome_have_invite),
                onClick = onHaveInvite,
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.WELCOME_INVITE),
            )
            VytaSecondaryButton(
                text = stringResource(R.string.welcome_login),
                onClick = onLogin,
                size = VytaButtonSize.Large,
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.WELCOME_LOGIN),
            )
        }
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun WelcomeScreenPreview() {
    VytaTheme { WelcomeScreen(onHaveInvite = {}, onLogin = {}) }
}
