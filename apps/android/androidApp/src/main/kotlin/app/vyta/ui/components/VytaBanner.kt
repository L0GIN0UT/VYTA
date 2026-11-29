package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val BannerBorder = 1.dp
private val ErrorBorder = 1.5.dp
private val BannerIconSize = 24.dp
private val BannerPaddingVertical = 10.dp
private val BannerPaddingHorizontal = 14.dp

/** Optional text action of a banner ("Повторить"); a 48 dp target. */
data class VytaBannerAction(
    val label: String,
    val onClick: () -> Unit,
)

/** Calm: status that loses nothing (offline). Error: something failed and needs the user's attention. */
enum class VytaBannerTone { Calm, Error }

/**
 * Status strip (offline, unsent records, a failed request). A live region, so a screen reader announces it when it
 * appears: polite for [VytaBannerTone.Calm], assertive for [VytaBannerTone.Error] unless [assertive] says otherwise
 * (a screen that already shows the error when it opens asks for polite, so it is not shouted at the user).
 * Calm is deliberately not an error
 * style: the data is safe on the phone, nothing is lost. Error keeps the surface and gets a 1.5 dp error border and
 * an error icon, so it never relies on colour alone.
 *
 * The [action] sits under the text, aligned to the end, so a long message never squeezes it.
 */
@Composable
fun VytaBanner(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    @DrawableRes icon: Int = R.drawable.ic_ph_wifi_slash,
    action: VytaBannerAction? = null,
    tone: VytaBannerTone = VytaBannerTone.Calm,
    assertive: Boolean = tone == VytaBannerTone.Error,
) {
    val colors = VytaTheme.colors
    val isError = tone == VytaBannerTone.Error
    val shape = if (title != null || action != null) VytaShapes.Button else VytaShapes.Control
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(shape)
                .background(if (isError) colors.surf else colors.surf2)
                .border(
                    if (isError) ErrorBorder else BannerBorder,
                    if (isError) colors.error else colors.dockLine,
                    shape,
                ).padding(horizontal = BannerPaddingHorizontal, vertical = BannerPaddingVertical)
                .semantics {
                    liveRegion = if (assertive) LiveRegionMode.Assertive else LiveRegionMode.Polite
                },
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M), verticalAlignment = Alignment.Top) {
            Icon(
                painter = painterResource(if (isError) R.drawable.ic_ph_warning_circle else icon),
                contentDescription = null,
                tint = if (isError) colors.error else colors.sec,
                modifier = Modifier.size(BannerIconSize),
            )
            Column(modifier = Modifier.weight(1f)) {
                if (title != null) {
                    Text(text = title, style = MaterialTheme.typography.titleSmall, color = colors.ink)
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (title != null) colors.sec else colors.ink,
                )
            }
        }
        if (action != null) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.End)
                        .heightIn(min = VytaSpacing.MinTouchTarget)
                        .clip(VytaShapes.Control)
                        .clickable(role = Role.Button, onClick = action.onClick)
                        .padding(horizontal = VytaSpacing.M),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = action.label, style = MaterialTheme.typography.labelMedium, color = colors.accentText)
            }
        }
    }
}

@VytaPreviews
@Composable
private fun BannerPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            VytaBanner(text = "Нет сети: записи сохраняются на телефоне и отправятся позже")
            VytaBanner(
                title = "Не все записи отправлены",
                text = "Сервер не принял часть записей. Можно отправить их ещё раз.",
                icon = R.drawable.ic_ph_cloud_warning,
                action = VytaBannerAction("Повторить", {}),
            )
            VytaBanner(
                title = "Не удалось связаться с сервером",
                text = "Проверьте интернет и попробуйте ещё раз. Почта и пароль остались в полях.",
                action = VytaBannerAction("Повторить", {}),
                tone = VytaBannerTone.Error,
            )
        }
    }
}
