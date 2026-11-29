package app.vyta.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val EmblemSize = 112.dp
private val EmblemIconSize = 56.dp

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
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VytaSpacing.Xl, vertical = VytaSpacing.Xxl),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.L, Alignment.CenterVertically),
        ) {
            Box(
                modifier = Modifier.size(EmblemSize).clip(CircleShape).background(colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_fork_knife_fill),
                    contentDescription = stringResource(R.string.welcome_brand_description),
                    tint = colors.accentText,
                    modifier = Modifier.size(EmblemIconSize),
                )
            }
            Text(
                text = stringResource(R.string.welcome_title),
                style = MaterialTheme.typography.displaySmall,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.welcome_body),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.sec,
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.Screen).padding(bottom = VytaSpacing.L),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.welcome_invite_only),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
            VytaPrimaryButton(
                text = stringResource(R.string.welcome_have_invite),
                onClick = onHaveInvite,
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.WELCOME_INVITE),
            )
            VytaTextButton(
                text = stringResource(R.string.welcome_login),
                onClick = onLogin,
                modifier = Modifier.testTag(AuthTags.WELCOME_LOGIN),
            )
        }
    }
}

@VytaPreviews
@Composable
private fun WelcomeScreenPreview() {
    VytaTheme { WelcomeScreen(onHaveInvite = {}, onLogin = {}) }
}
