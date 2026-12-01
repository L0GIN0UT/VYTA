@file:Suppress("MatchingDeclarationName") // the screen's test tags sit beside it

package app.vyta.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.vyta.BuildConfig
import app.vyta.R
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

object AboutTags {
    const val SCREEN = "about_screen"
    const val SOURCES = "about_sources"
}

/** Version and the credit that the licence of the product data (Open Food Facts, ODbL) requires. */
@Composable
fun AboutAppScreen(
    version: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsFrame(
        title = stringResource(R.string.about_app_title),
        onBack = onBack,
        modifier = modifier,
        tag = AboutTags.SCREEN,
    ) {
        SurfaceCard {
            Column(modifier = Modifier.padding(VytaSpacing.L)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = VytaTheme.colors.ink,
                )
                Caption(stringResource(R.string.about_version, version))
            }
        }
        SurfaceCard(modifier = Modifier.testTag(AboutTags.SOURCES)) {
            Column(modifier = Modifier.padding(VytaSpacing.L)) {
                Text(
                    text = stringResource(R.string.about_sources_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = VytaTheme.colors.ink,
                )
                Caption(stringResource(R.string.about_sources_body))
            }
        }
    }
}

@Composable
fun AboutAppRoot(onBack: () -> Unit) {
    AboutAppScreen(version = BuildConfig.VERSION_NAME, onBack = onBack)
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun AboutPreview() {
    VytaTheme { AboutAppScreen("0.4.9", {}) }
}
