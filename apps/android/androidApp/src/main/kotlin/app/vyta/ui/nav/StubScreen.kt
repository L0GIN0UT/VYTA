package app.vyta.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.vyta.R
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/**
 * Placeholder of a screen whose slice has not landed yet; every route has one so navigation, the
 * back stack and the bottom bar can be exercised end to end. Replaced screen by screen in the feature slices.
 */
@Composable
fun StubScreen(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                // Bottom inset is left to the scaffold's bottom bar or the screen's own content.
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
    ) {
        VytaTopBar(onBack = onBack)
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = VytaSpacing.Xxl),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge,
                color = VytaTheme.colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.stub_body),
                style = MaterialTheme.typography.bodyLarge,
                color = VytaTheme.colors.sec,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@VytaPreviews
@Composable
private fun StubScreenPreview() {
    VytaTheme { StubScreen(title = "Дневник", onBack = {}) }
}
